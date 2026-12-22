package net.interstellarai.leavenow.tfl

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf

fun fixture(name: String): String =
    checkNotNull(object {}.javaClass.getResource("/tfl/$name.json")) { "No fixture $name" }.readText()

fun MockRequestHandleScope.respondJson(body: String) =
    respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8"))
