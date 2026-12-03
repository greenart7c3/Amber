package com.greenart7c3.nostrsigner.cli

object Exit {
    const val OK = 0
    const val ERROR = 1
    const val USAGE = 2
    const val NOT_PAIRED = 3
    const val REJECTED = 4
    const val TIMEOUT = 5
    const val UNREACHABLE = 6
}

class CliError(
    override val message: String,
    val code: Int = Exit.ERROR,
) : Exception(message)
