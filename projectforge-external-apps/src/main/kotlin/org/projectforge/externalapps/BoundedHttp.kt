/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2026 Micromata GmbH, Germany (www.micromata.com)
//
// ProjectForge is dual-licensed.
//
// This community edition is free software; you can redistribute it and/or
// modify it under the terms of the GNU General Public License as published
// by the Free Software Foundation; version 3 of the License.
//
// This community edition is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
// Public License for more details.
//
// You should have received a copy of the GNU General Public License along
// with this program; if not, see http://www.gnu.org/licenses/.
//
/////////////////////////////////////////////////////////////////////////////


package org.projectforge.externalapps

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * A call of an app with a total timeout and a size limit on the answer: the timeout of a [HttpRequest] alone ends with
 * the headers, a body sent slowly or without end would hold the thread and fill the heap.
 */
object BoundedHttp {
    /**
     * Sends [request] and reads its answer within [timeoutSeconds] and up to [maxBytes]; an [IllegalStateException]
     * otherwise (the exchange is cancelled).
     */
    fun send(httpClient: HttpClient, request: HttpRequest, timeoutSeconds: Long, maxBytes: Long): HttpResponse<ByteArray> {
        val future = httpClient.sendAsync(request) { CappedBody(maxBytes) }
        return try {
            future.get(timeoutSeconds, TimeUnit.SECONDS)
        } catch (ex: TimeoutException) {
            future.cancel(true)
            throw LimitExceeded("No answer within $timeoutSeconds s.")
        } catch (ex: ExecutionException) {
            (ex.cause as? LimitExceeded)?.let { throw it }
            throw IllegalStateException(ex.cause?.message ?: ex.message)
        }
    }

    /** The answer took longer than the timeout or was larger than the limit (the app did answer). */
    class LimitExceeded(message: String) : IllegalStateException(message)

    /** Reads an answer up to [max] bytes; a larger one fails (and the exchange is cancelled). */
    private class CappedBody(private val max: Long) : HttpResponse.BodySubscriber<ByteArray> {
        private val result = CompletableFuture<ByteArray>()
        private val out = java.io.ByteArrayOutputStream()
        private var subscription: Flow.Subscription? = null

        override fun getBody(): CompletionStage<ByteArray> = result

        override fun onSubscribe(subscription: Flow.Subscription) {
            this.subscription = subscription
            subscription.request(Long.MAX_VALUE)
        }

        override fun onNext(item: List<ByteBuffer>) {
            if (result.isDone) return
            for (buffer in item) {
                if (out.size() + buffer.remaining().toLong() > max) {
                    subscription?.cancel()
                    result.completeExceptionally(LimitExceeded("The answer is larger than $max bytes."))
                    return
                }
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                out.write(bytes)
            }
        }

        override fun onError(throwable: Throwable) {
            result.completeExceptionally(throwable)
        }

        override fun onComplete() {
            result.complete(out.toByteArray())
        }
    }
}
