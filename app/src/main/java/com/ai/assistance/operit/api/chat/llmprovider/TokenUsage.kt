package com.ai.assistance.operit.api.chat.llmprovider

import com.ai.assistance.operit.data.model.ModelConfigData
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Base64
import org.json.JSONObject

/** Only the configured model and a local grouping key belong in the ledger. Never trust a response as a label. */
internal data class UsageModel(val service: String, val model: String) {
    companion object {
        fun of(config: ModelConfigData, endpoint: String = EndpointCompleter.completeEndpoint(config.endpoint)): UsageModel {
            val binding = config.id + "\u0000" + endpoint
            val digest = MessageDigest.getInstance("SHA-256").digest(binding.toByteArray())
            return UsageModel(Base64.getUrlEncoder().withoutPadding().encodeToString(digest), config.model)
        }
    }
}

data class TokenUsage(val input: Long, val output: Long, val total: Long, val cached: Long?) {
    init {
        require(input in 0L..Int.MAX_VALUE && output in 0L..Int.MAX_VALUE && total in 0L..Int.MAX_VALUE)
        require(cached == null || cached in 0L..input)
    }

    companion object {
        // optLong coerces strings, fractions and missing fields to numbers. Those are not reported counts.
        private fun JSONObject.count(name: String): Long? {
            val value = opt(name)
            if (value !is Int && value !is Long) return null
            return (value as Number).toLong().takeIf { it in 0L..Int.MAX_VALUE }
        }

        fun fromResponse(response: JSONObject): TokenUsage? {
            val usage = response.optJSONObject("usage") ?: return null
            val input = usage.count("prompt_tokens") ?: return null
            val output = usage.count("completion_tokens") ?: return null
            val total = usage.count("total_tokens") ?: return null
            val details = usage.optJSONObject("prompt_tokens_details")
            if (!usage.isNull("prompt_tokens_details") && details == null) return null
            val nested = details?.count("cached_tokens")
            val direct = usage.count("cached_tokens")
            if (details != null && !details.isNull("cached_tokens") && nested == null) return null
            if (!usage.isNull("cached_tokens") && direct == null) return null
            // These name the same input tokens. Some services put a zero in details and report hits at the top level.
            val cached = when {
                nested != null && nested > 0 -> nested
                direct != null -> direct
                else -> nested
            }
            if (cached != null && cached > input) return null
            return TokenUsage(input, output, total, cached)
        }
    }
}

/** Yuan per million tokens. A single input price and a separate cache tariff are distinct pricing modes. */
internal data class ModelRate(val input: BigDecimal, val output: BigDecimal, val cached: BigDecimal?) {
    init {
        require(listOfNotNull(input, output, cached).all { it.signum() >= 0 && it.scale() in 0..8 && it.precision() - it.scale() <= 9 })
        require(cached == null || cached.signum() > 0)
    }

    fun cost(usage: TokenUsage): BigDecimal? {
        val inputCost = if (cached == null || cached.compareTo(input) == 0 || usage.input == 0L) {
            input * usage.input.toBigDecimal()
        } else {
            val hits = usage.cached ?: return null
            input * (usage.input - hits).toBigDecimal() + cached * hits.toBigDecimal()
        }
        return (inputCost + output * usage.output.toBigDecimal()).movePointLeft(6)
    }
}

internal data class ModelProfile(
    val options: OpenAiOptions = OpenAiOptions(),
    val rate: ModelRate? = null,
    val contextK: Int? = null
) {
    init { require(contextK == null || contextK in 1..1_000_000) }
}

internal data class UsageTotals(
    val calls: Long = 0,
    val input: Long = 0,
    val output: Long = 0,
    val total: Long = 0,
    val cacheReports: Long = 0,
    val cacheInput: Long = 0,
    val cached: Long = 0,
    val priced: Long = 0,
    val cost: BigDecimal = BigDecimal.ZERO
) {
    operator fun plus(other: UsageTotals) = UsageTotals(
        Math.addExact(calls, other.calls), Math.addExact(input, other.input),
        Math.addExact(output, other.output), Math.addExact(total, other.total),
        Math.addExact(cacheReports, other.cacheReports), Math.addExact(cacheInput, other.cacheInput),
        Math.addExact(cached, other.cached), Math.addExact(priced, other.priced), cost + other.cost
    )
}

internal data class UsageDay(val model: UsageModel, val date: LocalDate)

internal data class UsageRecord(
    val model: UsageModel, val time: LocalDateTime, val tokens: TokenUsage, val cost: BigDecimal?
) {
    val day get() = UsageDay(model, time.toLocalDate())

    fun totals(): UsageTotals {
        val hits = tokens.cached
        val fee = cost
        return UsageTotals(
            1, tokens.input, tokens.output, tokens.total,
            if (hits == null) 0 else 1, if (hits == null) 0 else tokens.input,
            if (hits == null) 0 else hits, if (fee == null) 0 else 1,
            if (fee == null) BigDecimal.ZERO else fee
        )
    }
}

internal data class UsageLedger(
    val profiles: Map<UsageModel, ModelProfile> = emptyMap(),
    val recent: List<UsageRecord> = emptyList(),
    val archive: Map<UsageDay, UsageTotals> = emptyMap()
) {
    fun profile(model: UsageModel) = profiles.getOrDefault(model, ModelProfile())

    fun withProfile(model: UsageModel, profile: ModelProfile) =
        copy(profiles = if (profile == ModelProfile()) profiles - model else profiles + (model to profile))

    fun record(value: UsageRecord): UsageLedger {
        val cutoff = value.day.date.minusDays(30)
        val (old, keep) = recent.partition { it.day.date < cutoff }
        val history = if (old.isEmpty()) archive else archive.toMutableMap().apply {
            for (entry in old) merge(entry.day, entry.totals(), UsageTotals::plus)
        }
        return copy(recent = listOf(value) + keep, archive = history)
    }

    fun daily(): Map<UsageDay, UsageTotals> = archive.toMutableMap().apply {
        for (entry in recent) merge(entry.day, entry.totals(), UsageTotals::plus)
    }

    fun clearUsage() = UsageLedger(profiles)
}
