package com.apkup.util

import android.content.Context

class Stringer(val context: Context) {

    private fun localizedContext(): Context = AppLocaleManager.wrapContext(context)

    @Suppress("UNCHECKED_CAST", "SENSELESS_COMPARISON")
    fun get(id: Int): String {
        val ctx = localizedContext()
        return (ctx.getString(id) as String?) ?: ctx.resources.getString(id)
    }

    @Suppress("UNCHECKED_CAST", "SENSELESS_COMPARISON")
    fun get(id: Int, vararg params: Any?): String {
        val ctx = localizedContext()
        return (ctx.getString(id, *params) as String?) ?: ctx.resources.getString(id, *params)
    }

}
