package com.knightindustries.knighttraining.core.net

/** Canned answers by URL (iOS's `StubURLProtocol`): every request is recorded with its headers. */
class StubHttp(var handler: (url: String) -> HttpResponse? = { null }) : HttpGet {
    val requests = mutableListOf<Pair<String, Map<String, String>>>()

    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse? {
        synchronized(requests) { requests += url to headers }
        return handler(url)
    }

    /** The path of a request, without its query. */
    companion object {
        fun ok(body: String) = HttpResponse(200, body, emptyMap())

        fun status(code: Int, body: String = "") = HttpResponse(code, body, emptyMap())

        fun path(url: String): String = java.net.URI(url).path
    }
}
