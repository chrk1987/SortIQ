package com.storiq.app.ui.screens

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.storiq.app.data.Formatters

private const val TAG = "AiAssistantViewModel"

sealed interface AiUiState {
  data object Idle : AiUiState
  data object Loading : AiUiState
  data class Streaming(val text: String) : AiUiState
  data class Success(val text: String, val is10GbPlan: Boolean = false) : AiUiState
  data class Error(val message: String) : AiUiState
}

class AiAssistantViewModel : ViewModel() {
  private val generativeModel by lazy {
    Firebase.ai.generativeModel(
      modelName = "gemini-3.5-flash-lite",
      generationConfig = generationConfig {
        thinkingConfig = thinkingConfig {
          thinkingLevel = ThinkingLevel.MINIMAL
        }
      }
    )
  }

  private val _uiState = MutableStateFlow<AiUiState>(AiUiState.Idle)
  val uiState: StateFlow<AiUiState> = _uiState.asStateFlow()

  /**
   * @param storageContext anonymous totals only (counts & sizes, no file names) from the on-device scan.
   * @param plan safe-cleanup breakdown used for the plan answer and the offline fallback.
   */
  fun askAi(prompt: String, storageContext: String, plan: List<Triple<String, Int, Long>>) {
    if (prompt.isBlank()) return
    viewModelScope.launch {
      _uiState.value = AiUiState.Loading
      val isPlanQuery = PLAN_WORDS.any { prompt.contains(it, ignoreCase = true) }
      val planText = buildPlanText(plan)

      try {
        val fullPrompt = buildString {
          append("You are StorIQ AI, a careful storage assistant inside an Android cleaner app. ")
          append("Never recommend deleting original photos or personal memories. Be concise (under 180 words), use short bullet points. ")
          append("The user's real on-device scan results: $storageContext ")
          if (isPlanQuery) append("The app's safe cleanup plan contains: $planText Explain this plan step by step with the real numbers. ")
          append("User question: $prompt")
        }
        val buffer = StringBuilder()
        generativeModel.generateContentStream(fullPrompt).collect { chunk ->
          val delta = chunk.text
          if (!delta.isNullOrEmpty()) {
            buffer.append(delta)
            _uiState.value = AiUiState.Streaming(buffer.toString())
          }
        }
        val result = buffer.toString()
        _uiState.value = if (result.isNotBlank()) AiUiState.Success(result, is10GbPlan = isPlanQuery && plan.isNotEmpty())
        else offlineAnswer(isPlanQuery, plan, planText)
      } catch (e: Exception) {
        Log.w(TAG, "Gemini unavailable, using on-device answer", e)
        _uiState.value = offlineAnswer(isPlanQuery, plan, planText)
      }
    }
  }

  private fun offlineAnswer(isPlanQuery: Boolean, plan: List<Triple<String, Int, Long>>, planText: String): AiUiState {
    if (plan.isEmpty()) {
      return AiUiState.Success(
        "Your scan found nothing that is safe to remove automatically. Review Large Videos and WhatsApp Media manually; " +
          "back up big videos to Drive with the share button, then delete them to free space."
      )
    }
    val total = plan.sumOf { it.third }
    val text = buildString {
      append("🎯 Safe Space Recovery Plan (computed on your device)\n\n")
      plan.forEachIndexed { i, (label, count, bytes) ->
        append("✅ ${i + 1}. $label: $count files, ${Formatters.size(bytes)}\n")
      }
      append("\n🎉 Total you can free safely: ${Formatters.size(total)}\n")
      append("🛡️ Originals, best shots, WhatsApp media and large videos are left for you to decide.")
      if (!isPlanQuery) append("\n\nTip: ask \"Create my safe space recovery plan\" to pre-select these files.")
    }
    return AiUiState.Success(text, is10GbPlan = true)
  }

  private fun buildPlanText(plan: List<Triple<String, Int, Long>>): String =
    if (plan.isEmpty()) "nothing safe to remove." else
      plan.joinToString("; ") { "${it.first}: ${it.second} files (${Formatters.size(it.third)})" } +
        ". Total ${Formatters.size(plan.sumOf { it.third })}."

  private companion object {
    val PLAN_WORDS = listOf("plan", "free", "space", "clean", "gb")
  }
}

@Composable
fun AiAssistantScreen(
  initialPrompt: String? = null,
  storageContext: String = "",
  planBreakdown: List<Triple<String, Int, Long>> = emptyList(),
  onApplyPlan: () -> Long = { 0L },
  onNavigateToCleanup: () -> Unit = {},
  summary: com.storiq.app.data.StorageSummary = com.storiq.app.data.StorageSummary(),
  viewModel: AiAssistantViewModel = viewModel()
) {
  val uiState by viewModel.uiState.collectAsState()
  var inputQuery by remember { mutableStateOf("") }
  var planApplied by remember { mutableStateOf(false) }
  var appliedBytes by remember { mutableLongStateOf(0L) }

  LaunchedEffect(initialPrompt) {
    if (!initialPrompt.isNullOrBlank() && uiState is AiUiState.Idle) {
      inputQuery = initialPrompt
      viewModel.askAi(initialPrompt, storageContext, planBreakdown)
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
      Spacer(modifier = Modifier.width(8.dp))
      Text("AI Memory Curator", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }

    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f)
        .padding(horizontal = 10.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      // Storage health & memory vault (moved from Home)
      item {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          MetricTile(
            icon = Icons.Default.HealthAndSafety,
            tint = androidx.compose.ui.graphics.Color(0xFF4CAF50),
            label = "Health Score",
            value = if (summary.hasScanned) "${summary.healthScore}/100 (${summary.healthLabel})" else "Scan to rate",
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            icon = Icons.Default.Security,
            tint = MaterialTheme.colorScheme.primary,
            label = "Memory Vault",
            value = if (summary.hasScanned) "%,d Protected".format(summary.protectedCount) else "—",
            modifier = Modifier.weight(1f)
          )
        }
      }

      // AI space recovery plan (moved from Home): asks the assistant directly
      item {
        Card(
          shape = RoundedCornerShape(12.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
          onClick = {
            inputQuery = "Create my safe space recovery plan"
            planApplied = false
            viewModel.askAi(inputQuery, storageContext, planBreakdown)
          },
          modifier = Modifier.fillMaxWidth().testTag("ai_recovery_plan_card")
        ) {
          Row(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp)) {
              Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp))
              }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text("⚡ AI Space Recovery Plan", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
              Text(
                if (summary.hasScanned) "Safely free up to ${Formatters.size(summary.potentialCleanupBytes)} without touching your memories"
                else "Scan first, then get a plan that keeps every original safe",
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
              )
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
          }
        }
      }

      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(12.dp)) {
            Text(
              text = "Meet your Gemini-powered storage assistant",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
              text = "Ask questions about organizing photos, freeing space without deleting memories, or get custom cleanup plans.",
              style = MaterialTheme.typography.bodySmall,
              fontSize = 11.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }

      // Quick suggestions chips
      item {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text("Suggested questions:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            SuggestionChip(
              onClick = {
                inputQuery = "Create my safe space recovery plan"
                viewModel.askAi(inputQuery, storageContext, planBreakdown)
              },
              label = { Text("⚡ Safe cleanup plan", fontSize = 11.sp) }
            )
            SuggestionChip(
              onClick = {
                inputQuery = "Clean WhatsApp memes & greetings"
                viewModel.askAi(inputQuery, storageContext, planBreakdown)
              },
              label = { Text("WhatsApp memes", fontSize = 11.sp) }
            )
            SuggestionChip(
              onClick = {
                inputQuery = "Which photos are 100% safe to keep?"
                viewModel.askAi(inputQuery, storageContext, planBreakdown)
              },
              label = { Text("Protect vault", fontSize = 11.sp) }
            )
          }
        }
      }

      // Output response card
      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(12.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = "StorIQ AI Insight",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
              )
              Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
              ) {
                Text(
                  text = "Protected Vault Active",
                  style = MaterialTheme.typography.labelSmall,
                  fontSize = 9.sp,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
              }
            }
            Spacer(modifier = Modifier.height(6.dp))

            when (val state = uiState) {
              is AiUiState.Idle -> {
                Text(
                  text = "Tap a suggestion or type your question below to consult Gemini AI about your device storage.",
                  style = MaterialTheme.typography.bodyMedium,
                  fontSize = 12.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
              is AiUiState.Loading -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                  Spacer(modifier = Modifier.width(10.dp))
                  Text("Gemini is analyzing your storage...", style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp)
                }
              }
              is AiUiState.Streaming -> {
                Text(text = state.text, style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp)
              }
              is AiUiState.Success -> {
                Text(text = state.text, style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp)

                // If this is the 10GB plan response, show interactive Apply Plan CTA
                if (state.is10GbPlan) {
                  Spacer(modifier = Modifier.height(12.dp))
                  if (!planApplied) {
                    Button(
                      onClick = {
                        appliedBytes = onApplyPlan()
                        planApplied = true
                      },
                      shape = RoundedCornerShape(10.dp),
                      modifier = Modifier
                        .fillMaxWidth()
                        .testTag("apply_10gb_plan_btn")
                    ) {
                      Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(modifier = Modifier.width(8.dp))
                      Text("Apply plan: select ${planBreakdown.sumOf { it.second }} files (${Formatters.size(planBreakdown.sumOf { it.third })})", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                  } else {
                    Card(
                      shape = RoundedCornerShape(10.dp),
                      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                      modifier = Modifier.fillMaxWidth()
                    ) {
                      Row(
                        modifier = Modifier
                          .fillMaxWidth()
                          .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                      ) {
                        Column {
                          Text("Plan applied: ${Formatters.size(appliedBytes)} selected", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                          Text("Recommended files pre-selected for review", style = MaterialTheme.typography.bodySmall, fontSize = 10.sp)
                        }
                        Button(
                          onClick = onNavigateToCleanup,
                          shape = RoundedCornerShape(8.dp),
                          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                          modifier = Modifier.testTag("review_10gb_btn")
                        ) {
                          Text("Review & Clean", fontSize = 11.sp, maxLines = 1, softWrap = false)
                        }
                      }
                    }
                  }
                }
              }
              is AiUiState.Error -> {
                Text(text = state.message, style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
              }
            }
          }
        }
      }

      // Input Field
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically
        ) {
          OutlinedTextField(
            value = inputQuery,
            onValueChange = { inputQuery = it },
            placeholder = { Text("Ask StorIQ AI...", fontSize = 12.sp) },
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
              .weight(1f)
              .testTag("ai_input_field"),
            singleLine = true
          )
          Spacer(modifier = Modifier.width(6.dp))
          Button(
            onClick = { viewModel.askAi(inputQuery, storageContext, planBreakdown) },
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
              .height(48.dp)
              .testTag("ai_send_btn"),
            contentPadding = PaddingValues(horizontal = 12.dp)
          ) {
            Icon(Icons.Default.Send, contentDescription = "Send", modifier = Modifier.size(16.dp))
          }
        }
      }

      item {
        Spacer(modifier = Modifier.height(8.dp))
      }
    }
  }
}

@Composable
private fun MetricTile(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  tint: androidx.compose.ui.graphics.Color,
  label: String,
  value: String,
  modifier: Modifier = Modifier
) {
  Card(
    shape = RoundedCornerShape(10.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    modifier = modifier
  ) {
    Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
      Spacer(modifier = Modifier.width(6.dp))
      Column {
        Text(label, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 11.sp, fontWeight = FontWeight.Bold)
      }
    }
  }
}
