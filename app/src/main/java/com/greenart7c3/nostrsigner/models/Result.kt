package com.greenart7c3.nostrsigner.models

import kotlinx.serialization.Serializable

@Serializable
data class Result(
    val `package`: String?,
    val signature: String?,
    val result: String?,
    val rejected: Boolean?,
    val id: String?,
)
