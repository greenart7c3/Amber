package com.greenart7c3.nostrsigner.desktop.core

import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import jdk.net.ExtendedSocketOptions

@Suppress("NoComments")
internal fun isSameUserPeer(client: SocketChannel, socketPath: Path): Boolean = // Windows AF_UNIX lacks SO_PEERCRED; the owner-only socket under the user profile guards access there.
    ExtendedSocketOptions.SO_PEERCRED !in client.supportedOptions() ||
        runCatching {
            client.getOption(ExtendedSocketOptions.SO_PEERCRED).user().name == Files.getOwner(socketPath).name
        }.getOrDefault(false)
