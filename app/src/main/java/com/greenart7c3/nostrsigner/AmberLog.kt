package com.greenart7c3.nostrsigner

import android.util.Log

object AmberLog {
    fun v(tag: String, message: String) {
        if (BuildConfig.DEBUG) Log.v(tag, message)
    }

    fun v(tag: String, message: String?, throwable: Throwable?) {
        if (BuildConfig.DEBUG) Log.v(tag, message, throwable)
    }

    fun d(tag: String, message: String) {
        if (BuildConfig.DEBUG) Log.d(tag, message)
    }

    fun d(tag: String, message: String?, throwable: Throwable?) {
        if (BuildConfig.DEBUG) Log.d(tag, message, throwable)
    }

    fun i(tag: String, message: String) {
        if (BuildConfig.DEBUG) Log.i(tag, message)
    }

    fun i(tag: String, message: String?, throwable: Throwable?) {
        if (BuildConfig.DEBUG) Log.i(tag, message, throwable)
    }

    fun w(tag: String, message: String) {
        if (BuildConfig.DEBUG) Log.w(tag, message)
    }

    fun w(tag: String, message: String?, throwable: Throwable?) {
        if (BuildConfig.DEBUG) Log.w(tag, message, throwable)
    }

    fun e(tag: String, message: String) {
        if (BuildConfig.DEBUG) Log.e(tag, message)
    }

    fun e(tag: String, message: String?, throwable: Throwable?) {
        if (BuildConfig.DEBUG) Log.e(tag, message, throwable)
    }
}
