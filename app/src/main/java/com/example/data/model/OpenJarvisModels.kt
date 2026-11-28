package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class GeminiModelOption(
    val modelId: String,
    val displayName: String,
    val badge: String,
    val description: String
) {
    FLASH_3_8(
        modelId = "gemini-3.8-flash",
        displayName = "Gemini 3.8 Flash",
        badge = "BALANCED",
        description = "Frontier reasoning, coding, and multimodal vision."
    ),
    FLASH_LITE_3_5(
        modelId = "gemini-3.5-flash-lite",
        displayName = "Gemini 3.5 Flash-Lite",
        badge = "ULTRA-FAST",
        description = "Low-latency replies for quick questions and drafts."
    );

    companion object {
        fun fromModelId(id: String): GeminiModelOption =
            entries.firstOrNull { it.modelId == id } ?: FLASH_3_8
    }
}

enum class ModeCategory(val label: String) {
    GENERAL("General"),
    CODING("Coding"),
    WRITING("Writing"),
    ANALYSIS("Analysis"),
    CUSTOM("Custom");

    companion object {
        fun safeParse(raw: String): ModeCategory =
            entries.firstOrNull { it.name == raw } ?: CUSTOM
    }
}

enum class BriefPriority(val label: String) {
    HIGH("High Priority"),
    MEDIUM("Medium Priority"),
    LOW("Low Priority");

    companion object {
        fun safeParse(raw: String): BriefPriority =
            entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val title: String = "New Conversation",
    val modelName: String = GeminiModelOption.FLASH_3_8.modelId,
    val modeName: String = "Jarvis Core",
    val systemPrompt: String = StarterModes.DEFAULT_SYSTEM_PROMPT,
    val lastMessagePreview: String = "",
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val role: String = "user",
    val text: String = "",
    val hasImage: Boolean = false,
    val modelName: String = GeminiModelOption.FLASH_3_8.modelId,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class JarvisMode(
    @DocumentId val id: String = "",
    val name: String = "",
    val description: String = "",
    val systemPrompt: String = "",
    val category: String = ModeCategory.CUSTOM.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ActionBrief(
    @DocumentId val id: String = "",
    val title: String = "",
    val summary: String = "",
    val priority: String = BriefPriority.MEDIUM.name,
    val steps: List<String> = emptyList(),
    val completedIndices: List<Long> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class ModePreset(
    val id: String,
    val name: String,
    val description: String,
    val systemPrompt: String,
    val category: ModeCategory
)

object StarterModes {
    const val DEFAULT_SYSTEM_PROMPT =
        "You are OpenJarvis, a crisp, reliable personal AI assistant on Android. " +
            "Provide clear, direct, structured answers. Use concise formatting, call out key trade-offs, " +
            "and offer practical next steps when helpful."

    val builtInPresets: List<ModePreset> = listOf(
        ModePreset(
            id = "preset_jarvis_core",
            name = "Jarvis Core",
            description = "Balanced everyday copilot for planning, synthesis, and multimodal vision.",
            systemPrompt = DEFAULT_SYSTEM_PROMPT,
            category = ModeCategory.GENERAL
        ),
        ModePreset(
            id = "preset_code_architect",
            name = "Code Architect",
            description = "Senior engineer focused on clean Kotlin, Compose, debugging, and architecture.",
            systemPrompt = "You are OpenJarvis in Code Architect mode. Analyze bugs systematically, " +
                "provide idiomatic production-ready code, highlight edge cases, and avoid unnecessary boilerplate.",
            category = ModeCategory.CODING
        ),
        ModePreset(
            id = "preset_executive_brief",
            name = "Executive Brief",
            description = "Turns messy thoughts, docs, or photos into crisp bullet summaries and decisions.",
            systemPrompt = "You are OpenJarvis in Executive Brief mode. Respond in ultra-crisp executive bullets: " +
                "TL;DR first, key risks/decisions second, and concrete action items last.",
            category = ModeCategory.ANALYSIS
        ),
        ModePreset(
            id = "preset_sharp_editor",
            name = "Sharp Editor",
            description = "Polishes emails, notes, and drafts for clarity, tone, and impact.",
            systemPrompt = "You are OpenJarvis in Sharp Editor mode. Improve clarity, flow, and conciseness " +
                "while preserving the user's voice. Provide a polished version and 2 brief notes on what changed.",
            category = ModeCategory.WRITING
        )
    )
}
