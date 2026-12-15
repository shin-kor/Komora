package eu.kanade.tachiyomi.ui.komora.atoon

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.widget.Toast
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal object AtoonPerformance {
    val enabled = MutableStateFlow(false)
    val alerts = MutableStateFlow(true)
    val report = MutableStateFlow("")
    private lateinit var app: Application
    private val samples = ArrayDeque<Long>()
    private val timings = ArrayDeque<Long>()
    private val warnings = ArrayDeque<String>()
    private val lastWarnings = mutableMapOf<String, Long>()
    private val network = AtomicLong()
    private val errors = AtomicLong()
    private val views = AtomicInteger()
    private val pending = AtomicInteger()
    private var peak = 0L
    @Volatile private var pressureUntil = 0L
    private val prefs get() = app.getSharedPreferences("atoon-performance", 0)

    fun initialize(application: Application) {
        if (::app.isInitialized) return
        app = application
        enabled.value = prefs.getBoolean("enabled", false)
        alerts.value = prefs.getBoolean("alerts", true)
        warnings.addAll(prefs.getString("warnings", "").orEmpty().lines().filter { it.isNotBlank() }.takeLast(100))
        if (warnings.isNotEmpty()) report.value = "이전 이상 기록:\n" + warnings.joinToString("\n")
        val owner = ProcessLifecycleOwner.get()
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                enabled.collectLatest { active ->
                    if (!active) return@collectLatest
                    readExitHistory()
                    while (true) {
                        val values = withContext(Dispatchers.IO) {
                            val info = Debug.MemoryInfo()
                            Debug.getMemoryInfo(info)
                            val rt = Runtime.getRuntime()
                            Triple(info.totalPss.toLong() / 1024, (rt.totalMemory() - rt.freeMemory()) / 1048576, Debug.getNativeHeapAllocatedSize() / 1048576)
                        }
                        sample(values.first, values.second, values.third)
                        delay(5000)
                    }
                }
            }
        }
    }

    fun setEnabled(value: Boolean) {
        if (!::app.isInitialized) return
        prefs.edit().putBoolean("enabled", value).apply()
        enabled.value = value
    }

    fun setAlerts(value: Boolean) {
        if (!::app.isInitialized) return
        prefs.edit().putBoolean("alerts", value).apply()
        alerts.value = value
    }

    fun pressure() {
        pressureUntil = SystemClock.elapsedRealtime() + 60_000L
        if (enabled.value) warn("memory-pressure", "Android 메모리 부족 신호: 사전 로딩 60초 제한", true)
    }

    fun underPressure() = SystemClock.elapsedRealtime() < pressureUntil
    fun request() { if (enabled.value) network.incrementAndGet() }
    fun failure() { if (enabled.value) errors.incrementAndGet() }
    fun viewOpened() { views.incrementAndGet(); request() }
    fun viewClosed() { views.decrementAndGet() }
    fun queue(size: Int) { if (enabled.value) pending.set(size) }

    @Synchronized fun preview(ms: Long) {
        if (!enabled.value) return
        if (timings.size >= 100) timings.removeFirst()
        timings.addLast(ms)
    }

    @Synchronized private fun warn(key: String, message: String, severe: Boolean = false) {
        if (!enabled.value || !::app.isInitialized) return
        val now = SystemClock.elapsedRealtime()
        if (now - (lastWarnings[key] ?: -300_000L) < 300_000L) return
        lastWarnings[key] = now
        if (warnings.size >= 100) warnings.removeFirst()
        warnings.addLast("${System.currentTimeMillis()}: $message")
        prefs.edit().putString("warnings", warnings.joinToString("\n")).apply()
        if (severe && alerts.value) ProcessLifecycleOwner.get().lifecycleScope.launch {
            if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                Toast.makeText(app, message, Toast.LENGTH_LONG).show()
        }
    }

    private suspend fun readExitHistory() {
        if (Build.VERSION.SDK_INT < 30) return
        val exits = withContext(Dispatchers.IO) {
            runCatching { app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 5) }.getOrDefault(emptyList())
        }
        val last = prefs.getLong("last-exit", 0L)
        for (exit in exits.sortedBy { it.timestamp }) {
            if (exit.timestamp > last && exit.reason in setOf(3, 4, 5, 6)) {
                warn("exit-${exit.timestamp}", "이전 프로세스 종료: reason=${exit.reason}, PSS=${exit.pss / 1024} MB")
            }
        }
        prefs.edit().putLong("last-exit", maxOf(last, exits.maxOfOrNull { it.timestamp } ?: 0L)).apply()
    }

    @Synchronized private fun sample(pss: Long, java: Long, native: Long) {
        if (!enabled.value) return
        peak = maxOf(peak, pss)
        if (samples.size >= 360) samples.removeFirst()
        samples.addLast(pss)
        if (samples.size >= 120 && samples.size % 12 == 0) {
            val first = samples.takeLast(120).take(24).average()
            val last = samples.takeLast(24).average()
            if (last - first > 100 && last > first * 1.5) warn("growth", "메모리 증가 의심: 최근 10분 PSS 평균 ${first.toInt()} → ${last.toInt()} MB (누수 확정 아님)")
        }
        if (timings.size >= 10 && timings.takeLast(10).count { it >= 500 } >= 7)
            warn("preview", "최근 미리보기 10회 중 7회 이상 500ms 지연")
        val average = if (timings.isEmpty()) "--" else timings.average().toInt().toString()
        report.value = "프로세스 PSS: $pss MB · 최대: $peak MB\nJava: $java MB · Native: $native MB\n" +
            AtoonRepository.get(app).performance() + "\n미리보기 최초 Bitmap 평균: $average ms (${timings.size}회)\n" +
            "Atoon 요청: ${network.get()} · 실패: ${errors.get()} · 수집용 WebView: ${views.get()}\n" +
            "사전 수집 미완료 작품: ${pending.get()}\n" +
            "PSS 기록: ${samples.joinToString(", ")}\n\n성능 이상 기록:\n" +
            warnings.joinToString("\n").ifBlank { "없음" }
    }

    @Synchronized fun clear() {
        samples.clear(); timings.clear(); warnings.clear(); lastWarnings.clear()
        peak = 0L; network.set(0); errors.set(0); pending.set(0)
        report.value = ""
        if (::app.isInitialized) prefs.edit().remove("warnings").apply()
    }
}
