package com.ai.assistance.operit.api.chat.llmprovider

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.LocalDate
import java.time.LocalTime

/** Closed format. A persisted entry cannot contain messages, headers, role IDs, tools or response JSON. */
internal object UsageCodec {
    private fun <T : Any> DataOutputStream.optional(value: T?, put: (T) -> Unit) {
        writeBoolean(value != null)
        if (value != null) put(value)
    }

    private fun <T> DataInputStream.optional(readValue: () -> T): T? = if (readBoolean()) readValue() else null

    fun encode(ledger: UsageLedger): ByteArray {
        val bytes = ByteArrayOutputStream()
        val models = buildSet {
            addAll(ledger.profiles.keys)
            ledger.recent.forEach { add(it.model) }
            ledger.archive.keys.forEach { add(it.model) }
        }.withIndex().associate { it.value to it.index }
        DataOutputStream(bytes).use { out ->
            with(out) {
                writeInt(1)
                writeInt(models.size)
                for (model in models.keys) {
                    writeUTF(model.service)
                    writeUTF(model.model)
                    optional(ledger.profiles[model]) { profile ->
                        val options = profile.options
                        writeBoolean(options.firstSystemAsUser)
                        writeBoolean(options.otherSystemAsUser)
                        optional(options.thinking, ::writeBoolean)
                        writeBoolean(options.streaming)
                        writeBoolean(options.includeUsage)
                        optional(options.temperature, ::writeDouble)
                        optional(options.topP, ::writeDouble)
                        writeUTF(options.headerJson)
                        writeUTF(options.parameterJson)
                        optional(profile.rate) { rate ->
                            writeUTF(rate.input.toPlainString())
                            writeUTF(rate.output.toPlainString())
                            optional(rate.cached) { writeUTF(it.toPlainString()) }
                        }
                        optional(profile.contextK, ::writeInt)
                    }
                }
                writeInt(ledger.recent.size)
                for (entry in ledger.recent) {
                    writeInt(models.getValue(entry.model))
                    writeLong(entry.day.date.toEpochDay())
                    writeLong(entry.time.toLocalTime().toNanoOfDay())
                    writeLong(entry.tokens.input)
                    writeLong(entry.tokens.output)
                    writeLong(entry.tokens.total)
                    optional(entry.tokens.cached, ::writeLong)
                    optional(entry.cost) { writeUTF(it.toPlainString()) }
                }
                writeInt(ledger.archive.size)
                for ((day, totals) in ledger.archive) {
                    writeInt(models.getValue(day.model))
                    writeLong(day.date.toEpochDay())
                    writeLong(totals.calls)
                    writeLong(totals.input)
                    writeLong(totals.output)
                    writeLong(totals.total)
                    writeLong(totals.cacheReports)
                    writeLong(totals.cacheInput)
                    writeLong(totals.cached)
                    writeLong(totals.priced)
                    writeUTF(totals.cost.toPlainString())
                }
            }
        }
        return bytes.toByteArray()
    }

    private fun DataInputStream.count() = readInt().also { require(it in 0..available()) }

    fun decode(bytes: ByteArray): UsageLedger = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        with(input) {
            require(readInt() == 1)
            val profiles = mutableMapOf<UsageModel, ModelProfile>()
            val models = List(count()) {
                val model = UsageModel(readUTF(), readUTF())
                if (readBoolean()) {
                    val options = OpenAiOptions(
                        readBoolean(), readBoolean(), optional(::readBoolean), readBoolean(),
                        readBoolean(), optional(::readDouble), optional(::readDouble), readUTF(), readUTF()
                    )
                    val rate = optional {
                        ModelRate(readUTF().toBigDecimal(), readUTF().toBigDecimal(), optional { readUTF().toBigDecimal() })
                    }
                    profiles[model] = ModelProfile(options, rate, optional(::readInt))
                }
                model
            }
            val recent = List(count()) {
                val model = models[readInt()]
                val time = LocalDate.ofEpochDay(readLong()).atTime(LocalTime.ofNanoOfDay(readLong()))
                val usage = TokenUsage(readLong(), readLong(), readLong(), optional(::readLong))
                UsageRecord(model, time, usage, optional { readUTF().toBigDecimal() })
            }
            val archive = mutableMapOf<UsageDay, UsageTotals>()
            repeat(count()) {
                val day = UsageDay(models[readInt()], LocalDate.ofEpochDay(readLong()))
                archive[day] = UsageTotals(readLong(), readLong(), readLong(), readLong(), readLong(),
                    readLong(), readLong(), readLong(), readUTF().toBigDecimal())
            }
            check(available() == 0)
            UsageLedger(profiles, recent, archive)
        }
    }
}
