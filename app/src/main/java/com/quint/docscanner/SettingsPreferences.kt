package com.quint.docscanner

import android.content.Context
import android.content.SharedPreferences

/** What the app stores about itself. The archive has its own store. */
fun settingsPreferences(context: Context): SharedPreferences =
    context.getSharedPreferences("settings", Context.MODE_PRIVATE)
