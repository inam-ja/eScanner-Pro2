package com.escanner.pro

import android.content.Context

object ObdSessionHolder {
    @Volatile
    private var instance: Elm327ReadOnlyClient? = null

    fun get(context: Context): Elm327ReadOnlyClient {
        return instance ?: synchronized(this) {
            instance ?: Elm327ReadOnlyClient(context.applicationContext).also { instance = it }
        }
    }
}
