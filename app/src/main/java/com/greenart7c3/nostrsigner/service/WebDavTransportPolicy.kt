package com.greenart7c3.nostrsigner.service

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object WebDavTransportPolicy {
    fun requireSecureServerUrl(serverUrl: String) {
        val url = serverUrl.trim().toHttpUrlOrNull()
        require(url != null && url.host.isNotBlank()) { "WebDAV server URL could not be parsed" }
        require(url.isHttps) { "WebDAV requires an HTTPS server URL" }
        require(url.username.isEmpty() && url.password.isEmpty()) {
            "WebDAV server URLs must not contain credentials — use the username and password fields"
        }
        require(url.query == null && url.fragment == null) {
            "WebDAV server URLs must not contain a query or a fragment"
        }
    }

    fun buildFileUrl(serverUrl: String, fileName: String): HttpUrl {
        require(
            fileName.isNotBlank() &&
                fileName != "." &&
                fileName != ".." &&
                !fileName.contains('/') &&
                !fileName.contains('\\'),
        ) {
            "Invalid WebDAV file name"
        }
        val base = serverUrl.trim().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("WebDAV server URL could not be parsed")
        val url = base.newBuilder().addPathSegment(fileName).build()
        requireSecureServerUrl(url.toString())
        return url
    }
}
