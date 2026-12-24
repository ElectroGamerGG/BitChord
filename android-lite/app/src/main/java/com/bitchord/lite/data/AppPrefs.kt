package com.bitchord.lite.data

import android.content.Context
import android.content.SharedPreferences
import com.bitchord.lite.model.RepeatMode

object AppPrefs {
    private const val PREFS_NAME = "bitchord_lite_prefs"
    private const val KEY_ALBUM_ART_ENABLED = "album_art_enabled"
    private const val KEY_SHOW_FOLDER_PATHS = "show_folder_paths"
    private const val KEY_SHUFFLE = "shuffle_enabled"
    private const val KEY_REPEAT_MODE = "repeat_mode"

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    // Off by default for 512 MB RAM safety.
    fun isAlbumArtEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_ALBUM_ART_ENABLED, false)
    }

    fun setAlbumArtEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ALBUM_ART_ENABLED, enabled).apply()
    }

    fun isShowFolderPaths(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_FOLDER_PATHS, false)
    }

    fun setShowFolderPaths(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_FOLDER_PATHS, show).apply()
    }

    fun isShuffleEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHUFFLE, false)
    }

    fun setShuffleEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHUFFLE, enabled).apply()
    }

    fun getRepeatMode(context: Context): RepeatMode {
        val ordinal = prefs(context).getInt(KEY_REPEAT_MODE, RepeatMode.OFF.ordinal)
        return RepeatMode.fromOrdinal(ordinal)
    }

    fun setRepeatMode(context: Context, mode: RepeatMode) {
        prefs(context).edit().putInt(KEY_REPEAT_MODE, mode.ordinal).apply()
    }
}
