package com.tacorian.fireplace.data

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Finds Proflame WiFi modules on the phone's current network: probes every address in the local
 * subnet (capped at the surrounding /24) for the module's port, then confirms each hit with the
 * Proflame handshake so other devices that happen to use the port are skipped.
 */
object FireplaceScanner {
  /** Addresses of the modules found, in address order. Empty when there's no IPv4 network. */
  suspend fun scan(context: Context): List<String> = withContext(Dispatchers.IO) {
    val candidates = subnetHosts(context)
    val gate = Semaphore(PARALLEL)
    coroutineScope {
      candidates.map { host ->
        async {
          gate.withPermit {
            host.takeIf { portOpen(it) && runCatching { ProflameOneShot.exchange(it) }.isSuccess }
          }
        }
      }.awaitAll().filterNotNull()
    }
  }

  private fun subnetHosts(context: Context): List<String> {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val link = cm.getLinkProperties(cm.activeNetwork) ?: return emptyList()
    val la = link.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return emptyList()
    val own = la.address.address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
    val prefix = la.prefixLength.coerceIn(MIN_PREFIX, 30)
    val size = 1L shl (32 - prefix)
    val network = own and (size - 1).inv()
    return (1 until size - 1)
      .map { network + it }
      .filter { it != own }
      .map { ip -> (3 downTo 0).joinToString(".") { ((ip shr (it * 8)) and 0xFF).toString() } }
  }

  private fun portOpen(host: String): Boolean = runCatching {
    Socket().use { it.connect(InetSocketAddress(host, ProflameClient.PORT), CONNECT_TIMEOUT_MS) }
  }.isSuccess

  /** Never scan more than a /24, so a large network doesn't turn into thousands of probes. */
  private const val MIN_PREFIX = 24
  private const val PARALLEL = 64
  private const val CONNECT_TIMEOUT_MS = 500
}
