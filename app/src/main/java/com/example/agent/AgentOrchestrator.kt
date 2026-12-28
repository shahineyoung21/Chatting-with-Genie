package com.example.agent

import android.util.Log
import com.example.data.AgentRepository
import com.example.model.AgentMemory
import com.example.model.AgentStep
import com.example.model.AppLanguage
import com.example.model.ChatMessage
import com.example.model.MemoryCategory
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class AgentExecutionResult(
    val finalAnswer: String,
    val steps: List<AgentStep>,
    val savedMemory: String? = null
)

class AgentOrchestrator(
    private val repository: AgentRepository,
    private val webSearchTool: WebSearchTool = WebSearchTool()
) {
    private val stepSchema = Schema.obj(
        properties = mapOf(
            "thought" to Schema.string(description = "Brief reasoning about what to do next."),
            "tool" to Schema.enumeration(
                values = listOf("search", "calculate", "save_memory", "finish"),
                description = "Tool to invoke or 'finish' to deliver the final response."
            ),
            "input" to Schema.string(
                description = "Search query, math expression, memory fact to store, or final response text."
            ),
            "memoryCategory" to Schema.enumeration(
                values = listOf("preference", "fact", "task", "general"),
                description = "Category when tool is save_memory."
            )
        ),
        optionalProperties = listOf("memoryCategory")
    )

    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                temperature = 0.4f
                responseMimeType = "application/json"
                responseSchema = stepSchema
            }
        )
    }

    suspend fun runAgent(
        userId: String,
        userPrompt: String,
        language: AppLanguage,
        history: List<ChatMessage>,
        memories: List<AgentMemory>,
        onStepUpdate: (stepNumber: Int, toolName: String, detail: String) -> Unit
    ): Result<AgentExecutionResult> {
        return try {
            val steps = mutableListOf<AgentStep>()
            var savedMemoryText: String? = null
            var finalAnswer: String? = null

            val memoryBlock = if (memories.isEmpty()) {
                "None yet."
            } else {
                memories.take(12).joinToString("\n") { "- [${it.category}] ${it.content}" }
            }

            val historyBlock = history.takeLast(8).joinToString("\n") { msg ->
                val speaker = if (msg.role == "user") "User" else "Genie"
                "$speaker: ${msg.text.take(600)}"
            }

            val targetLanguageDirective = if (language == AppLanguage.AR) {
                "Respond to the user in clear, natural Arabic (العربية). Keep the voice-friendly phrasing concise and accurate."
            } else {
                "Respond to the user in clear, natural English. Keep phrasing concise, helpful, and voice-friendly."
            }

            val systemInstructions = """
                You are "Genie" (العفريت), an autonomous bilingual AI agent with voice & tool capabilities.
                $targetLanguageDirective

                Available tools:
                1. "search": Look up live facts, news, or general knowledge on the web. Input = concise search query.
                2. "calculate": Evaluate exact mathematical expressions (+, -, *, /, %, ^, sqrt, sin, cos, tan, log, ln, abs, round, pi, e). Input = expression string.
                3. "save_memory": Store an important long-term user preference, personal fact, or ongoing task so you remember it in future chats. Input = concise memory note.
                4. "finish": End the loop and deliver the complete, helpful final answer to the user. Input = final answer text.

                Rules:
                - Use tools ONLY when helpful or needed for accuracy; for simple greetings or direct questions, you may go straight to "finish".
                - Never fabricate search results or calculation outputs.
                - Always return valid JSON matching the schema.
            """.trimIndent()

            val scratchpad = StringBuilder()
            scratchpad.appendLine(systemInstructions)
            scratchpad.appendLine()
            scratchpad.appendLine("[Long-Term Memory]:")
            scratchpad.appendLine(memoryBlock)
            if (historyBlock.isNotBlank()) {
                scratchpad.appendLine()
                scratchpad.appendLine("[Recent Conversation]:")
                scratchpad.appendLine(historyBlock)
            }
            scratchpad.appendLine()
            scratchpad.appendLine("[Current User Request]:")
            scratchpad.appendLine(userPrompt)

            for (stepIndex in 1..MAX_STEPS) {
                onStepUpdate(stepIndex, "thinking", "")

                val promptForStep = if (stepIndex == MAX_STEPS) {
                    "$scratchpad\n\n[Instruction]: You have reached the final step. You MUST choose tool='finish' and give your complete final answer in 'input'."
                } else {
                    scratchpad.toString()
                }

                val response = withTimeout(60_000L) {
                    model.generateContent(promptForStep)
                }

                val rawJson = response.text?.trim()
                    ?: throw IllegalStateException("AI model returned an empty response.")

                val json = JSONObject(rawJson)
                val thought = json.optString("thought").trim()
                val tool = json.optString("tool").trim().lowercase()
                val input = json.optString("input").trim()

                if (tool == "finish") {
                    finalAnswer = input.ifBlank { thought }
                    if (thought.isNotBlank()) {
                        steps.add(
                            AgentStep(
                                thought = thought,
                                toolName = "finish",
                                toolInput = "",
                                toolOutput = "Completed"
                            )
                        )
                    }
                    break
                }

                onStepUpdate(stepIndex, tool, input)

                val observation = when (tool) {
                    "search" -> webSearchTool.search(input, language)
                    "calculate" -> MathEvaluator.evaluate(input)
                    "save_memory" -> {
                        val category = MemoryCategory.fromKey(json.optString("memoryCategory"))
                        val saveRes = repository.saveMemory(
                            userId = userId,
                            content = input,
                            category = category,
                            source = "agent"
                        )
                        if (saveRes.isSuccess) {
                            savedMemoryText = input
                            "Saved to cloud memory: $input"
                        } else {
                            "Failed to save memory: ${saveRes.exceptionOrNull()?.localizedMessage}"
                        }
                    }
                    else -> "Unknown tool '$tool'. Use 'search', 'calculate', 'save_memory', or 'finish'."
                }

                steps.add(
                    AgentStep(
                        thought = thought,
                        toolName = tool,
                        toolInput = input,
                        toolOutput = observation.take(1800)
                    )
                )

                scratchpad.appendLine()
                scratchpad.appendLine("[Step $stepIndex] Tool: $tool | Input: $input")
                scratchpad.appendLine("Observation: $observation")
            }

            val resolvedAnswer = finalAnswer?.takeIf { it.isNotBlank() }
                ?: if (language == AppLanguage.AR) {
                    "عذراً، لم أتمكن من إتمام الاستنتاج النهائي. يرجى إعادة المحاولة."
                } else {
                    "I could not finalize the response. Please try again."
                }

            Result.success(
                AgentExecutionResult(
                    finalAnswer = resolvedAnswer,
                    steps = steps,
                    savedMemory = savedMemoryText
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Agent execution timed out", e)
            Result.failure(Exception("Request timed out after 60 seconds. Please try again.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Agent execution failed", e)
            Result.failure(e)
        }
    }

    private companion object {
        const val TAG = "AgentOrchestrator"
        const val MAX_STEPS = 6
    }
}
