package dev.pfongkye.ideas.ai

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A successful (2xx) reply. [body] is never logged. */
class CloudResponse(val code: Int, val body: String)

/**
 * The only class that talks to the network (R8, N4). It refuses the request before any I/O when
 * cloud use is not allowed, and hands the API key to the caller only through the [send] callback.
 */
class CloudGateway(
    private val client: OkHttpClient,
    private val config: AiConfig,
    private val secrets: SecretStore,
) {
    suspend fun send(
        capability: Capability,
        provider: Provider,
        build: (apiKey: String) -> Request,
    ): CloudResponse {
        if (config.onDeviceOnly) {
            throw AiException.CloudBlocked("On-device only is on, so nothing is sent to the cloud")
        }
        if (config.mode(capability) != ProcessingMode.CLOUD) {
            throw AiException.CloudBlocked("This step is set to run on the device, not in the cloud")
        }
        val key = secrets.get(provider)?.takeIf { it.isNotBlank() } ?: throw AiException.MissingApiKey(provider)
        return run(buildRequest(build, key))
    }

    /**
     * A request that carries no capture content and needs no key: the public model list. It is refused while
     * "Privacy: on-device only" is on, because that switch means no request leaves the phone. The capability modes do
     * not apply, so the list can be read while a step is set to the device. Callers serve the cache instead.
     */
    suspend fun sendPublic(request: Request): CloudResponse {
        if (config.onDeviceOnly) {
            throw AiException.CloudBlocked("On-device only is on, so nothing is sent to the cloud")
        }
        return run(request)
    }

    /**
     * A key check: one authenticated request to a metadata endpoint, with no capture content. Refused while
     * "Privacy: on-device only" is on. Not tied to a capability mode, because the key belongs to the provider.
     */
    suspend fun sendKeyTest(provider: Provider, build: (apiKey: String) -> Request): CloudResponse {
        if (config.onDeviceOnly) {
            throw AiException.CloudBlocked("On-device only is on, so nothing is sent to the cloud")
        }
        val key = secrets.get(provider)?.takeIf { it.isNotBlank() } ?: throw AiException.MissingApiKey(provider)
        return run(buildRequest(build, key))
    }

    private fun buildRequest(build: (apiKey: String) -> Request, key: String): Request = try {
        build(key)
    } catch (e: Exception) {
        // Deliberately drops the exception: OkHttp can put a rejected header value (the key) in its message.
        throw AiException.Unexpected(IllegalStateException("Could not build the request"))
    }

    private suspend fun run(request: Request): CloudResponse {
        val response = execute(request)
        response.use {
            if (it.isSuccessful) return CloudResponse(it.code, it.body.string())
            throw httpError(it)
        }
    }

    private suspend fun execute(request: Request): Response = try {
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resume(response)
                }
            })
        }
    } catch (e: IOException) {
        // Deliberately drops the message: it can contain the URL.
        throw AiException.Network(IOException(e.javaClass.simpleName))
    }

    private fun httpError(response: Response): AiException.Http {
        val code = response.code
        val retryable = code == 408 || code == 429 || code in 500..599
        return AiException.Http(code, retryable)
    }
}
