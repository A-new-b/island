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

    private var refundableDay: LocalDate? = null

    fun used(): Int = synchronized(lock) { count(today()) }

    /** Call just before dispatch. A failed disk write must stop the outgoing request. */
    fun reserve(limit: Int): Boolean = synchronized(lock) {
        if (limit <= 0) return@synchronized false
        val day = today()
        val current = count(day)
        if (current >= limit) return@synchronized false
        persist(day, current + 1)
        refundableDay = day
        true
    }

    /**
     * Only for the latest successful reservation, before any bytes have been sent.
     * Serialize this short pre-dispatch window across both profiles. Never refund a timeout.
     */
    fun refund(): Unit = synchronized(lock) {
        val day = refundableDay ?: return@synchronized
        refundableDay = null
        val current = count(day)
        if (current > 0) persist(day, current - 1)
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
