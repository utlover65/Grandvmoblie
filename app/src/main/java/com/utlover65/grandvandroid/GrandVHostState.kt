package com.utlover65.grandvandroid

import android.content.Context
import android.net.Uri

/** Persists the SAF tree permission reference so the foreground host can recover after process recreation. */
internal object GrandVHostState {
    private const val PREFS = "grandv-host-state"
    private const val TREE_URI = "tree_uri"

    fun saveTree(context: Context, uri: Uri) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TREE_URI, uri.toString()).apply()
    }

    fun loadTree(context: Context): Uri? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(TREE_URI, null)?.let(Uri::parse)
}
