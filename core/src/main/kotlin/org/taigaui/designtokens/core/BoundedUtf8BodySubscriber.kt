package org.taigaui.designtokens.core

import java.io.IOException
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.util.concurrent.Flow

internal class BoundedUtf8BodySubscriber(
    maxBytes: Long,
    private val downstream: HttpResponse.BodySubscriber<String> =
        HttpResponse.BodySubscribers.mapping(HttpResponse.BodySubscribers.ofByteArray()) {
            it.decodeToString(throwOnInvalidSequence = true)
        },
) : HttpResponse.BodySubscriber<String> by downstream {
    private lateinit var upstream: Flow.Subscription
    private var remaining = maxBytes

    override fun onSubscribe(subscription: Flow.Subscription) {
        upstream = subscription
        downstream.onSubscribe(subscription)
    }

    override fun onNext(item: List<ByteBuffer>) {
        if (remaining < 0) return

        remaining -= item.sumOf { it.remaining().toLong() }
        if (remaining < 0) {
            upstream.cancel()
            downstream.onError(IOException("HTTP response exceeds the byte limit"))
        } else {
            downstream.onNext(item)
        }
    }

    override fun onError(throwable: Throwable) {
        if (remaining >= 0) downstream.onError(throwable)
    }

    override fun onComplete() {
        if (remaining >= 0) downstream.onComplete()
    }
}
