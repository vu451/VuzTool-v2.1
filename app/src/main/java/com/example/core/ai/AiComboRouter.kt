package com.example.core.ai

import com.example.data.local.AiKeyConfigEntity
import com.example.data.model.AiProvider
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

enum class AiRouterStrategy(val id: String, val labelVi: String, val labelEn: String) {
  FAILOVER("failover", "Chuyển mạch lỗi", "Failover"),
  LATENCY_FIRST("latency_first", "Nhanh nhất (p50)", "Latency-First"),
  COST_FIRST("cost_first", "Tiết kiệm / Free", "Cost-First"),
  ROUND_ROBIN("round_robin", "Xoay vòng tải", "Round-Robin"),
}

enum class AiModelAlias(
  val alias: String,
  val labelVi: String,
  val labelEn: String,
  val defaultStrategy: AiRouterStrategy,
  val localOnly: Boolean = false,
) {
  FAST("nhanh", "Nhanh (Flash)", "Fast", AiRouterStrategy.LATENCY_FIRST),
  SMART("thong-minh", "Thông minh", "Smart", AiRouterStrategy.FAILOVER),
  CODE("code", "Lập trình (Code)", "Code", AiRouterStrategy.COST_FIRST),
  LOCAL_ONLY("local-only", "Chỉ Local (Ollama)", "Local-Only", AiRouterStrategy.COST_FIRST, localOnly = true),
}

enum class CircuitBreakerState {
  CLOSED,
  OPEN,
  HALF_OPEN,
}

data class ProviderTelemetrySnapshot(
  val providerId: String,
  val totalCalls: Long = 0L,
  val failedCalls: Long = 0L,
  val consecutiveFailures: Int = 0,
  val ewmaLatencyMs: Long = 0L,
  val totalTokens: Long = 0L,
  val circuitOpenedUntilMs: Long = 0L,
) {
  fun errorRatePercent(): Int {
    if (totalCalls <= 0L) return 0
    return ((failedCalls * 100L) / totalCalls).toInt().coerceIn(0, 100)
  }

  fun circuitState(nowMs: Long = System.currentTimeMillis()): CircuitBreakerState = when {
    circuitOpenedUntilMs <= 0L -> CircuitBreakerState.CLOSED
    nowMs < circuitOpenedUntilMs -> CircuitBreakerState.OPEN
    else -> CircuitBreakerState.HALF_OPEN
  }
}

/**
 * Thread-safe AI Combo Router supporting Failover, Latency-First, Cost-First, Round-Robin,
 * semantic model aliases ("nhanh", "thong-minh", "code", "local-only"), and Circuit Breaker cooldowns.
 */
object AiComboRouter {
  private const val FAILURE_THRESHOLD = 3
  private const val DEFAULT_COOLDOWN_MS = 60_000L

  private val telemetryMap = ConcurrentHashMap<String, ProviderTelemetrySnapshot>()
  private val rrCursor = AtomicInteger(0)

  fun resetForTesting() {
    telemetryMap.clear()
    rrCursor.set(0)
  }

  fun recordSuccess(
    providerId: String,
    latencyMs: Long,
    tokensUsed: Long = 0L,
  ) {
    telemetryMap.compute(providerId) { _, prev ->
      val cur = prev ?: ProviderTelemetrySnapshot(providerId = providerId)
      val safeLatency = latencyMs.coerceAtLeast(1L)
      val nextEwma = if (cur.ewmaLatencyMs <= 0L) {
        safeLatency
      } else {
        ((cur.ewmaLatencyMs * 7L) + (safeLatency * 3L)) / 10L
      }
      cur.copy(
        totalCalls = cur.totalCalls + 1L,
        consecutiveFailures = 0,
        ewmaLatencyMs = nextEwma,
        totalTokens = cur.totalTokens + tokensUsed.coerceAtLeast(0L),
        circuitOpenedUntilMs = 0L,
      )
    }
  }

  fun recordFailure(
    providerId: String,
    nowMs: Long = System.currentTimeMillis(),
    cooldownMs: Long = DEFAULT_COOLDOWN_MS,
  ) {
    telemetryMap.compute(providerId) { _, prev ->
      val cur = prev ?: ProviderTelemetrySnapshot(providerId = providerId)
      val nextStreak = cur.consecutiveFailures + 1
      val openUntil = if (nextStreak >= FAILURE_THRESHOLD) nowMs + cooldownMs else cur.circuitOpenedUntilMs
      cur.copy(
        totalCalls = cur.totalCalls + 1L,
        failedCalls = cur.failedCalls + 1L,
        consecutiveFailures = nextStreak,
        circuitOpenedUntilMs = openUntil,
      )
    }
  }

  fun snapshot(providerId: String): ProviderTelemetrySnapshot =
    telemetryMap[providerId] ?: ProviderTelemetrySnapshot(providerId = providerId)

  fun allSnapshots(): List<ProviderTelemetrySnapshot> =
    telemetryMap.values.sortedBy { it.providerId }

  fun rankComboCandidates(
    configs: List<AiKeyConfigEntity>,
    strategy: AiRouterStrategy,
    alias: AiModelAlias = AiModelAlias.FAST,
    hasKeyFor: (AiKeyConfigEntity) -> Boolean,
    nowMs: Long = System.currentTimeMillis(),
  ): List<AiKeyConfigEntity> {
    if (alias.localOnly) {
      return configs.filter { it.providerId == AiProvider.LOCAL.id }
    }

    val eligible = configs.filter { cfg ->
      val provider = AiProvider.fromId(cfg.providerId)
      val keyOk = provider == AiProvider.FIREBASE_AI || provider == AiProvider.LOCAL || hasKeyFor(cfg)
      val snap = snapshot(cfg.providerId)
      val circuitOk = snap.circuitState(nowMs) != CircuitBreakerState.OPEN
      keyOk && circuitOk
    }.ifEmpty {
      // Fallback: if all open, allow half-open / local / firebase so user isn't deadlocked
      configs.filter {
        val p = AiProvider.fromId(it.providerId)
        p == AiProvider.LOCAL || p == AiProvider.FIREBASE_AI || hasKeyFor(it)
      }
    }

    return when (strategy) {
      AiRouterStrategy.FAILOVER -> eligible.sortedWith(
        compareByDescending<AiKeyConfigEntity> { it.isDefault }
          .thenByDescending { it.isFallback }
          .thenBy { providerQualityRank(it.providerId, alias) },
      )
      AiRouterStrategy.LATENCY_FIRST -> eligible.sortedWith(
        compareBy<AiKeyConfigEntity> {
          val ewma = snapshot(it.providerId).ewmaLatencyMs
          if (ewma > 0L) ewma else Long.MAX_VALUE / 2
        }.thenByDescending { it.isDefault },
      )
      AiRouterStrategy.COST_FIRST -> eligible.sortedWith(
        compareBy<AiKeyConfigEntity> { costRank(it.providerId) }
          .thenByDescending { it.isDefault },
      )
      AiRouterStrategy.ROUND_ROBIN -> {
        if (eligible.size <= 1) eligible
        else {
          val shift = Math.floorMod(rrCursor.getAndIncrement(), eligible.size)
          eligible.drop(shift) + eligible.take(shift)
        }
      }
    }
  }

  private fun costRank(providerId: String): Int = when (providerId) {
    AiProvider.LOCAL.id -> 0
    AiProvider.FIREBASE_AI.id -> 1
    AiProvider.GEMINI.id -> 2
    AiProvider.DEEPSEEK.id -> 3
    AiProvider.CUSTOM_OPENAI.id -> 4
    AiProvider.OPENAI.id -> 5
    AiProvider.CLAUDE.id -> 6
    else -> 7
  }

  private fun providerQualityRank(providerId: String, alias: AiModelAlias): Int = when (alias) {
    AiModelAlias.CODE -> when (providerId) {
      AiProvider.LOCAL.id -> 1
      AiProvider.DEEPSEEK.id -> 2
      AiProvider.CLAUDE.id -> 3
      AiProvider.CUSTOM_OPENAI.id -> 4
      AiProvider.OPENAI.id -> 5
      AiProvider.GEMINI.id -> 6
      else -> 7
    }
    AiModelAlias.SMART -> when (providerId) {
      AiProvider.GEMINI.id -> 1
      AiProvider.CLAUDE.id -> 2
      AiProvider.OPENAI.id -> 3
      AiProvider.DEEPSEEK.id -> 4
      AiProvider.FIREBASE_AI.id -> 5
      AiProvider.CUSTOM_OPENAI.id -> 6
      else -> 7
    }
    else -> costRank(providerId)
  }
}
