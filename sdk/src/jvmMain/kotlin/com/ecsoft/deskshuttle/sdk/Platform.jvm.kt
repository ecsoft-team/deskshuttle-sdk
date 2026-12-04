package com.ecsoft.deskshuttle.sdk

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.util.Locale

internal actual fun defaultHttpClient(): HttpClient = HttpClient(CIO)

internal actual fun platformName(): String = "jvm"

public actual fun deviceLanguage(): String = Locale.getDefault().language.ifEmpty { "en" }
