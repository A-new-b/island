package app.island.plus

import android.content.Context
import java.time.LocalDate

/** A local-calendar-day counter shared by all profiles and companions in the app process. */
class Allowance internal constructor(
    private val ledger: Ledger,
    private val today: () -> LocalDate
) {
    constructor(context: Context) : this(PreferencesLedger(context), { LocalDate.now() })

    internal interface Ledger {
        fun read(day: LocalDate): Int
        fun write(day: LocalDate, count: Int): Boolean
    }

    // A different date gets a separate entry, including when the phone changes time zones.
    private class PreferencesLedger(context: Context) : Ledger {
        private val preferences = context.getSharedPreferences("allowance_v1", Context.MODE_PRIVATE)

        override fun read(day: LocalDate): Int = preferences.getInt(day.toString(), 0)

        // KTX edit returns Unit. We require the synchronous success bit before allowing a paid request.
        @android.annotation.SuppressLint("UseKtx")
        override fun write(day: LocalDate, count: Int): Boolean =
            preferences.edit().putInt(day.toString(), count).commit()
    }

    fun used(): Int = synchronized(lock) { count(today()) }

    /** Call just before dispatch. A failed disk write must stop the outgoing request. */
    fun reserve(limit: Int): Boolean = synchronized(lock) { debit(today(), limit) }

    private fun debit(day: LocalDate, limit: Int): Boolean {
        if (limit <= 0) return false
        val current = count(day)
        if (current >= limit) return false
        persist(day, current + 1)
        return true
    }

    internal fun charge(limit: Int, changed: () -> Unit = {}): RequestCharge = object : RequestCharge {
        private var attempted = false
        private var booked: LocalDate? = null

        override fun reserve() {
            synchronized(lock) {
                check(!attempted) { "请勿重复请求" }
                attempted = true
                val day = today()
                check(debit(day, limit)) { "今天的 AI 次数已用完" }
                booked = day
            }
            changed()
        }

        override fun abandonUnsent() {
            synchronized(lock) {
                val day = booked ?: return
                val current = count(day)
                if (current > 0) persist(day, current - 1)
                booked = null
            }
            changed()
        }
    }

    private fun count(day: LocalDate): Int = try {
        ledger.read(day).also { check(it >= 0) }
    } catch (_: Exception) {
        throw IllegalStateException("无法读取今日用量，已暂停模型请求")
    }

    private fun persist(day: LocalDate, count: Int) {
        try {
            check(ledger.write(day, count))
        } catch (_: Exception) {
            throw IllegalStateException("无法保存用量，请检查可用空间")
        }
    }

    private companion object {
        // Activity recreation can briefly leave two instances using the same preferences.
        val lock = Any()
    }
}
