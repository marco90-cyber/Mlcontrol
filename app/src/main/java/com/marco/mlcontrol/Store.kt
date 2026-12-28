package com.marco.mlcontrol

import android.content.Context

const val PORT = 8765

fun prefs(ctx: Context) = ctx.getSharedPreferences("mlcontrol", Context.MODE_PRIVATE)
