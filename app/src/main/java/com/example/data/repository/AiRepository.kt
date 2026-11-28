package com.example.data.repository

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.BriefPriority
import com.example.data.model.ChatMessage
import com.example.data.model.GeminiModelOption
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AiRepository"

data class GeneratedBriefPayload(
    val title: String,
    val summary: String,
    val priority: BriefPriority,
    val steps: List<String>
)

class AiRepository {

    private val briefSchema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string(description = "Concise title for the action brief (max 100 chars)"),
            "summary" to Schema.string(description = "Crisp 1-3 sentence executive summary"),
            "priority" to Schema.enumeration(
                values = listOf("HIGH", "MEDIUM", "LOW"),
                description = "Overall urgency level"
            ),
            "steps" to Schema.array(
                items = Schema.string(),
                description = "Ordered, concrete actionable steps (3 to 8 steps)"
            )
        )
    )

    private val briefModel by lazy {
        Firebase.ai.generativeModel(
            modelName = GeminiModelOption.FLASH_3_8.modelId,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = briefSchema
            },
            systemInstruction = content {
                text(
                    "You are OpenJarvis Action Planner. Convert the user's goal, notes, or image into " +
                        "a concise, immediately executable action brief."
                )
            }
        )
    }

    fun streamAssistantReply(
        modelOption: GeminiModelOption,
        systemPrompt: String,
        history: List<ChatMessage>,
        userPrompt: String,
        imageBitmap: Bitmap? = null
    ): Flow<String> = flow {
        val model = Firebase.ai.generativeModel(
            modelName = modelOption.modelId,
            systemInstruction = content {
                text(systemPrompt.ifBlank { "You are OpenJarvis, a helpful personal AI assistant." })
            }
        )

        val geminiHistory = history.takeLast(16).map { msg ->
            content(role = if (msg.role == "model") "model" else "user") {
                text(msg.text)
            }
        }

        val currentTurnContent = content("user") {
            if (imageBitmap != null) {
                image(imageBitmap)
            }
            text(userPrompt)
        }

        val chat = model.startChat(history = geminiHistory)
        val accumulated = StringBuilder()

        withTimeout(60_000L) {
            chat.sendMessageStream(currentTurnContent).collect { chunk ->
                val part = chunk.text.orEmpty()
                if (part.isNotEmpty()) {
                    accumulated.append(part)
                    emit(accumulated.toString())
                }
            }
        }

        if (accumulated.isBlank()) {
            throw IllegalStateException("Gemini returned an empty response.")
        }
    }

    suspend fun generateStructuredBrief(
        goalOrNotes: String,
        imageBitmap: Bitmap? = null
    ): Result<GeneratedBriefPayload> {
        return try {
            val response = withTimeout(60_000L) {
                val inputContent = content {
                    if (imageBitmap != null) {
                        image(imageBitmap)
                    }
                    text(goalOrNotes.trim())
                }
                briefModel.generateContent(inputContent)
            }

            val jsonString = response.text
                ?: return Result.failure(IllegalStateException("Model returned an empty response."))

            val json = JSONObject(jsonString)
            val title = json.optString("title", "Action Brief").trim().take(120)
            val summary = json.optString("summary", "").trim().take(1500)
            val priority = BriefPriority.safeParse(json.optString("priority", "MEDIUM"))
            val stepsArray = json.optJSONArray("steps")
            val steps = buildList {
                if (stepsArray != null) {
                    for (i in 0 until stepsArray.length()) {
                        val step = stepsArray.optString(i).trim()
                        if (step.isNotEmpty()) add(step.take(240))
                    }
                }
            }.take(20)

            if (steps.isEmpty()) {
                return Result.failure(IllegalStateException("No actionable steps were generated."))
            }

            Result.success(
                GeneratedBriefPayload(
                    title = title.ifEmpty { "Action Brief" },
                    summary = summary.ifEmpty { "Action plan generated by OpenJarvis." },
                    priority = priority,
                    steps = steps
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Brief generation timed out", e)
            Result.failure(Exception("Generation timed out after 60 seconds. Please try again.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Structured brief generation failed", e)
            Result.failure(e)
        }
    }
}
