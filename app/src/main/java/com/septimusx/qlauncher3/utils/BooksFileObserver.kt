package com.septimusx.qlauncher3.utils

import android.os.FileObserver
import android.util.Log
import java.io.File

class BooksFileObserver(
    private val booksDir: File,
    private val onFilesChanged: () -> Unit
) : FileObserver(booksDir.absolutePath, CLOSE_WRITE or DELETE or MOVED_TO or MOVED_FROM or CREATE or DELETE_SELF) {

    companion object {
        private const val TAG = "BooksFileObserver"
        val SUPPORTED_FORMATS = listOf("epub", "azw3", "pdf", "mobi")
    }

    private var isStarted = false

    override fun startWatching() {
        if (!booksDir.exists()) {
            Log.w(TAG, "Books directory does not exist: " + booksDir.path)
            return
        }
        if (!isStarted) {
            super.startWatching()
            isStarted = true
            Log.d(TAG, "Started watching: " + booksDir.path)
        }
    }

    override fun stopWatching() {
        if (isStarted) {
            super.stopWatching()
            isStarted = false
            Log.d(TAG, "Stopped watching: " + booksDir.path)
        }
    }

    override fun onEvent(event: Int, path: String?) {
        if (path == null) return
        val fullPath = File(booksDir, path)
        val extension = fullPath.extension.lowercase()
        if (extension !in SUPPORTED_FORMATS) return
        when (event and ALL_EVENTS) {
            CREATE, MOVED_TO -> {
                Log.d(TAG, "File created/added: " + path)
                onFilesChanged()
            }
            DELETE, MOVED_FROM -> {
                Log.d(TAG, "File deleted/moved: " + path)
                onFilesChanged()
            }
            CLOSE_WRITE -> {
                Log.d(TAG, "File modified: " + path)
                onFilesChanged()
            }
            DELETE_SELF -> {
                Log.w(TAG, "Books directory deleted")
                onFilesChanged()
            }
        }
    }

    override fun finalize() {
        try {
            stopWatching()
        } catch (e: Exception) {
            Log.e(TAG, "Error finalizing observer", e)
        }
        super.finalize()
    }
}
