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

package org.projectforge.framework.integration

import org.apache.hc.client5.http.classic.HttpClient
import org.apache.hc.core5.concurrent.Cancellable
import org.apache.hc.core5.http.ClassicHttpRequest
import org.springframework.http.HttpMethod
import org.springframework.http.client.ClientHttpRequest
import org.springframework.http.client.ClientHttpResponse
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.lang.ref.WeakReference
import java.net.SocketTimeoutException
import java.net.URI
import java.time.Duration
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Request factory aborting a request that isn't completed (sent, answered and the body read) within [deadline].
 * The socket and response timeouts of the client only limit the time of a single read: a server sending its
 * response very slowly (a few bytes now and then) would otherwise block the caller for hours.
 *
 * An aborted request fails with a [DeadlineTimeoutException] (a [SocketTimeoutException], so
 * [IntegrationErrors.isTimeout] recognizes it).
 */
internal class DeadlineRequestFactory(client: HttpClient, private val deadline: Duration) :
    HttpComponentsClientHttpRequestFactory(client) {
    /** The Apache request of the current [createRequest] call, set in [postProcessHttpRequest]. */
    private val currentRequest = ThreadLocal<Cancellable?>()

    override fun postProcessHttpRequest(request: ClassicHttpRequest) {
        super.postProcessHttpRequest(request)
        currentRequest.set(request as? Cancellable)
    }

    override fun createRequest(uri: URI, httpMethod: HttpMethod): ClientHttpRequest {
        val request: ClientHttpRequest
        val cancellable: Cancellable?
        try {
            request = super.createRequest(uri, httpMethod)
            cancellable = currentRequest.get()
        } finally {
            currentRequest.remove()
        }
        cancellable ?: return request
        return DeadlineRequest(request, Deadline(cancellable, deadline))
    }

    private class Deadline(request: Cancellable, private val timeout: Duration) {
        @Volatile
        private var exceeded = false

        // Weak: a finished request (and its body) isn't held until the task is removed.
        private val requestRef = WeakReference(request)

        private val task: ScheduledFuture<*> = scheduler.schedule({
            requestRef.get()?.let {
                exceeded = true
                it.cancel()
            }
        }, timeout.toMillis(), TimeUnit.MILLISECONDS)

        fun done() {
            task.cancel(false)
        }

        fun translate(e: IOException): IOException {
            return if (exceeded && e !is DeadlineTimeoutException) DeadlineTimeoutException(timeout, e) else e
        }
    }

    private class DeadlineRequest(private val delegate: ClientHttpRequest, private val deadline: Deadline) :
        ClientHttpRequest by delegate {
        override fun execute(): ClientHttpResponse {
            try {
                return DeadlineResponse(delegate.execute(), deadline)
            } catch (e: IOException) {
                deadline.done()
                throw deadline.translate(e)
            } catch (e: RuntimeException) {
                deadline.done()
                throw e
            }
        }
    }

    private class DeadlineResponse(private val delegate: ClientHttpResponse, private val deadline: Deadline) :
        ClientHttpResponse by delegate {
        override fun getBody(): InputStream {
            val body = try {
                delegate.body
            } catch (e: IOException) {
                throw deadline.translate(e)
            }
            return DeadlineInputStream(body, deadline)
        }

        override fun close() {
            deadline.done()
            delegate.close()
        }
    }

    private class DeadlineInputStream(input: InputStream, private val deadline: Deadline) : FilterInputStream(input) {
        override fun read(): Int = guard { super.read() }

        override fun read(b: ByteArray, off: Int, len: Int): Int = guard { super.read(b, off, len) }

        override fun skip(n: Long): Long = guard { super.skip(n) }

        override fun available(): Int = guard { super.available() }

        private inline fun <T> guard(block: () -> T): T {
            try {
                return block()
            } catch (e: IOException) {
                throw deadline.translate(e)
            }
        }
    }

    class DeadlineTimeoutException(deadline: Duration, cause: Throwable? = null) :
        SocketTimeoutException("Request not completed within $deadline, aborted.") {
        init {
            initCause(cause)
        }
    }

    companion object {
        private val scheduler = ScheduledThreadPoolExecutor(1) { runnable ->
            Thread(runnable, "http-request-deadline").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}
