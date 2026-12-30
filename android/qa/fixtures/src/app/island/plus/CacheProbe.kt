package app.island.plus

import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewTreeObserver
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.atomic.AtomicLong

/** Offline timing probe for the dedicated debug app. No system-wide input or live credential. */
internal class CacheProbe(private val runner: Instrumentation) {
    private val context = runner.targetContext

    private fun main(block: () -> Unit) {
        // Propagate assertion failures back to the instrumentation, never crash the UI thread.
        var result: Result<Unit>? = null
        runner.runOnMainSync { result = runCatching(block) }
        result!!.getOrThrow()
    }

    private fun waitUntil(test: () -> Boolean) {
        val stop = SystemClock.elapsedRealtime() + 8000
        while (!test()) {
            check(SystemClock.elapsedRealtime() < stop) { "Timed out" }
            SystemClock.sleep(12)
        }
    }

    fun measure(works: List<Work>, extra: List<Work>, used: Int): Long {
        require(context.packageName == "app.island.plus.fixture" && extra.size == 6)
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = runner.startActivitySync(intent) as MainActivity
        lateinit var vm: IslandViewModel
        main { vm = ViewModelProvider(activity)[IslandViewModel::class.java] }
        waitUntil {
            var ready = false
            main { ready = vm.ready && activity.hasWindowFocus() }
            ready
        }
        val expected = works + extra
        val observed = AtomicLong()
        val listener = ViewTreeObserver.OnDrawListener {
            if (vm.state.profile.feed.size == expected.size) observed.compareAndSet(0, SystemClock.uptimeMillis())
        }
        val root = activity.window.decorView
        SystemClock.sleep(900)
        main {
            check(root.width == 720 && root.height == 1560)
            check(vm.state.real && !vm.state.automatic && !vm.hasKey && !vm.busy && !vm.access)
            check(vm.state.profile.feed == works && vm.state.profile.reserve == extra)
            root.viewTreeObserver.addOnDrawListener(listener)
        }
        try {
            // Interact only with this exact Activity. Hold the final position to eliminate fling time.
            val down = SystemClock.uptimeMillis()
            fun touch(action: Int, y: Float): Long {
                var at = 0L
                main {
                    check(activity.hasWindowFocus())
                    at = SystemClock.uptimeMillis()
                    val event = MotionEvent.obtain(down, at, action, 327f, y, 0)
                    try {
                        event.source = InputDevice.SOURCE_TOUCHSCREEN
                        activity.dispatchTouchEvent(event)
                    } finally { event.recycle() }
                }
                return at
            }
            touch(MotionEvent.ACTION_DOWN, 1170f)
            repeat(24) {
                SystemClock.sleep(22)
                touch(MotionEvent.ACTION_MOVE, 1170f - 28f * (it + 1))
            }
            SystemClock.sleep(155)
            main { check(vm.state.profile.feed == works && observed.get() == 0L) }
            val release = touch(MotionEvent.ACTION_UP, 498f)
            waitUntil { observed.get() > 0L }
            SystemClock.sleep(400)
            main {
                val p = vm.state.profile
                check(p.feed == expected && p.reserve.isEmpty() && !p.autoClaimed)
                check(!vm.busy && !vm.access && vm.used == used && !vm.hasKey)
            }
            check(Allowance(context).used() == used)
            val elapsed = observed.get() - release
            check(elapsed >= 0)
            return elapsed
        } finally {
            main {
                root.viewTreeObserver.removeOnDrawListener(listener)
                activity.finish()
            }
        }
    }
}
