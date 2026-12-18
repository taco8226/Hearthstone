package com.tacorian.fireplace.data

import android.content.Context
import androidx.core.content.edit

/** The Proflame module's address as saved in Settings; blank until the user enters one. */
object FireplaceHost {
  private const val PREFS = "fireplace"
  private const val KEY = "host"

  fun get(context: Context): String =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null).orEmpty()

  fun set(context: Context, host: String) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY, host) }
}
