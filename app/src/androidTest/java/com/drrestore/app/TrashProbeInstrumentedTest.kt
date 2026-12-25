package com.drrestore.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drrestore.app.di.ServiceLocator
import com.drrestore.app.domain.format.ProbeReportFormatter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the exact Phase 1 probe on a device/emulator and prints the report to logcat:
 *   adb logcat -s DRRestoreProbe:I
 *
 * It asserts only that the probe completes and produces two answers — the *content* of the
 * answers depends on the device state, so it is logged rather than asserted.
 */
@RunWith(AndroidJUnit4::class)
class TrashProbeInstrumentedTest {

    @Test
    fun probeRunsAndProducesAnswers() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val useCase = ServiceLocator.runPhase1ProbeUseCase(context)
        val report = useCase()
        val rendered = ProbeReportFormatter.render(report)

        java.io.File(context.filesDir, "probe-report.txt").writeText(rendered)
        Log.i("DRRestoreProbe", "===== DR-RESTORE PROBE BEGIN =====")
        rendered.lines().forEach { Log.i("DRRestoreProbe", it) }
        Log.i("DRRestoreProbe", "===== DR-RESTORE PROBE END =====")

        assertTrue("report must contain the access snapshot", rendered.contains("access: sdk="))
        assertTrue("both questions must be answered", report.answers.size == 2)
        assertTrue(
            "answers must have a verdict",
            report.answers.all { it.verdict != null },
        )
    }
}
