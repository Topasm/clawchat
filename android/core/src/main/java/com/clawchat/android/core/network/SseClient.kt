package com.clawchat.android.core.network

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONObject
import java.time.ZoneId

/** Events emitted by the SSE chat stream. */
sealed interface SseEvent {
    /** Metadata about the stream (conversation ID, message ID). */
    data class Meta(val conversationId: String, val messageId: String) : SseEvent

    /** A text token from the assistant's response. */
    data class Token(val text: String) : SseEvent

    /** The server generated a title for the conversation. */
    data class TitleGenerated(val title: String) : SseEvent

    /** Stream completed successfully. */
    data object Done : SseEvent

    /** An error occurred during streaming. */
    data class Error(val message: String) : SseEvent
}

/**
 * Connects to the ClawChat SSE `/api/chat/stream` endpoint and emits
 * [SseEvent]s as a Kotlin [Flow]. The connection is closed when the
 * flow collector cancels.
 */
fun streamChat(
    client: OkHttpClient,
    baseUrl: String,
    conversationId: String,
    content: String,
    token: String,
): Flow<SseEvent> = callbackFlow {
    val json = JSONObject().apply {
        put("conversation_id", conversationId)
        put("content", content)
        // What "tomorrow at 3pm" is read in.
        put("timezone", ZoneId.systemDefault().id)
    }

    val request = Request.Builder()
        .url("$baseUrl/api/chat/stream")
        .addHeader("Authorization", "Bearer $token")
        .post(json.toString().toRequestBody("application/json".toMediaType()))
        .build()

    val listener = object : EventSourceListener() {
        override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
            // When backend sends named event types, use them directly
            when (type) {
                "meta" -> {
                    val obj = JSONObject(data)
                    trySend(SseEvent.Meta(
                        conversationId = obj.optString("conversation_id", ""),
                        messageId = obj.optString("message_id", ""),
                    ))
                    return
                }
                "token" -> { trySend(SseEvent.Token(data)); return }
                "title_generated" -> { trySend(SseEvent.TitleGenerated(data)); return }
                "done" -> { trySend(SseEvent.Done); close(); return }
            }

            // No event type header — parse JSON to determine event kind
            // (Backend sends `data: {"token": "..."}` without `event:` lines)
            if (data == "[DONE]") {
                trySend(SseEvent.Done)
                close()
                return
            }

            try {
                val obj = JSONObject(data)
                when {
                    obj.has("token") -> trySend(SseEvent.Token(obj.getString("token")))
                    obj.has("conversation_id") && obj.has("message_id") -> {
                        trySend(SseEvent.Meta(
                            conversationId = obj.getString("conversation_id"),
                            messageId = obj.getString("message_id"),
                        ))
                    }
                    obj.has("title_generated") -> trySend(SseEvent.TitleGenerated(obj.getString("title_generated")))
                    obj.has("done") -> { trySend(SseEvent.Done); close() }
                    obj.has("error") -> trySend(SseEvent.Error(obj.getString("error")))
                    // The reply is using a tool; the answer follows as tokens.
                    obj.has("tool_activity") -> Unit
                    else -> trySend(SseEvent.Token(data))
                }
            } catch (_: Exception) {
                // Not JSON — treat as raw token text
                trySend(SseEvent.Token(data))
            }
        }

        override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
            trySend(SseEvent.Error(t?.message ?: "SSE connection failed"))
            close()
        }

        override fun onClosed(eventSource: EventSource) {
            close()
        }
    }

    val factory = EventSources.createFactory(client)
    val eventSource = factory.newEventSource(request, listener)

    awaitClose {
        eventSource.cancel()
    }
}
