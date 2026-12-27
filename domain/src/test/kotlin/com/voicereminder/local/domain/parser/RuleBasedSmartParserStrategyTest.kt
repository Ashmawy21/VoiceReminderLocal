package com.voicereminder.local.domain.parser

import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.ReminderMode
import com.voicereminder.local.domain.result.AppResult
import com.voicereminder.local.domain.result.ReminderError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class RuleBasedSmartParserStrategyTest {

    private val parser = RuleBasedSmartParserStrategy()
    private val cairoZone = ZoneId.of("Africa/Cairo")

    // Fixed reference time: Monday, Dec 28, 2026 at 10:00 AM Cairo time
    private val baseMorningNow = ZonedDateTime.of(
        LocalDate.of(2026, 12, 28),
        LocalTime.of(10, 0),
        cairoZone
    ).toInstant()

    // Fixed reference time: Monday, Dec 28, 2026 at 4:00 PM (16:00) Cairo time
    private val baseAfternoonNow = ZonedDateTime.of(
        LocalDate.of(2026, 12, 28),
        LocalTime.of(16, 0),
        cairoZone
    ).toInstant()

    private fun parseSuccess(
        input: String,
        now: java.time.Instant = baseMorningNow,
        defaultAdvance: Int = 15
    ) = (parser.parse(input, now, cairoZone, defaultAdvance) as AppResult.Success).data

    @Test
    fun `01 empty or blank input returns EmptyTranscript failure`() {
        val result = parser.parse("   ", baseMorningNow, cairoZone, 15)
        assertTrue(result is AppResult.Failure)
        assertTrue((result as AppResult.Failure).error is ReminderError.EmptyTranscript)
    }

    @Test
    fun `02 untimed Egyptian Arabic command creates UNTIMED_NOTE without fake time`() {
        val draft = parseSuccess("فكرني أكلم أحمد")
        assertEquals(ReminderMode.UNTIMED_NOTE, draft.mode)
        assertNull(draft.dueAt)
        assertEquals(0, draft.advanceMinutes)
        assertEquals(RecurrenceRule.None, draft.recurrence)
        assertEquals("أكلم أحمد", draft.title)
    }

    @Test
    fun `03 untimed English command creates UNTIMED_NOTE without fake time`() {
        val draft = parseSuccess("Remind me to send the report to Mohamed")
        assertEquals(ReminderMode.UNTIMED_NOTE, draft.mode)
        assertNull(draft.dueAt)
        assertEquals(0, draft.advanceMinutes)
        assertEquals("send the report to Mohamed", draft.title)
    }

    @Test
    fun `04 explicit clock time 5 PM Egyptian Arabic`() {
        val draft = parseSuccess("فكرني أكلم أحمد الساعة 5 بالليل")
        assertEquals(ReminderMode.SCHEDULED, draft.mode)
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalDate.of(2026, 12, 28), zdt.toLocalDate())
        assertEquals(LocalTime.of(17, 0), zdt.toLocalTime())
        assertEquals(15, draft.advanceMinutes)
        assertEquals("أكلم أحمد", draft.title)
    }

    @Test
    fun `05 explicit clock time with Arabic-Indic numerals 9 AM rolls over to tomorrow when now is 10 AM`() {
        val draft = parseSuccess("اجتماع الفريق الساعة ٩ الصبح")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalDate.of(2026, 12, 29), zdt.toLocalDate())
        assertEquals(LocalTime.of(9, 0), zdt.toLocalTime())
        assertTrue(draft.isPastTimeRollover)
    }

    @Test
    fun `06 explicit clock time half past six`() {
        val draft = parseSuccess("التمرين الساعة 6 ونص")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalTime.of(18, 30), zdt.toLocalTime())
        assertEquals("التمرين", draft.title)
    }

    @Test
    fun `07 explicit clock time quarter to five (الا ربع)`() {
        val draft = parseSuccess("ميعاد الدكتور الساعة 5 إلا ربع")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalTime.of(16, 45), zdt.toLocalTime())
        assertEquals("ميعاد الدكتور", draft.title)
    }

    @Test
    fun `08 explicit 24-hour digital clock time 17_30`() {
        val draft = parseSuccess("ابعت التقرير لمحمد 17:30")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalTime.of(17, 30), zdt.toLocalTime())
        assertEquals("ابعت التقرير لمحمد", draft.title)
    }

    @Test
    fun `09 explicit English clock time at 8 pm`() {
        val draft = parseSuccess("Call mom at 8 pm")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalTime.of(20, 0), zdt.toLocalTime())
        assertEquals("Call mom", draft.title)
    }

    @Test
    fun `10 relative time 10 minutes marks advanceSkippedBecausePast when default is 15m`() {
        val draft = parseSuccess("فكرني أطفي الفرن بعد 10 دقايق", defaultAdvance = 15)
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalTime.of(10, 10), zdt.toLocalTime())
        assertTrue(draft.advanceSkippedBecausePast)
    }

    @Test
    fun `11 relative time quarter hour (بعد ربع ساعة)`() {
        val draft = parseSuccess("راجع الإيميل بعد ربع ساعة")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalTime.of(10, 15), zdt.toLocalTime())
        assertEquals("راجع الإيميل", draft.title)
    }

    @Test
    fun `12 relative time half hour (بعد نص ساعة)`() {
        val draft = parseSuccess("كلم العميل بعد نص ساعة")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalTime.of(10, 30), zdt.toLocalTime())
        assertFalse(draft.advanceSkippedBecausePast)
    }

    @Test
    fun `13 relative time two hours (بعد ساعتين)`() {
        val draft = parseSuccess("خد الدوا بعد ساعتين")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalTime.of(12, 0), zdt.toLocalTime())
    }

    @Test
    fun `14 relative time English in 45 minutes`() {
        val draft = parseSuccess("Check the build in 45 minutes")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalTime.of(10, 45), zdt.toLocalTime())
        assertEquals("Check the build", draft.title)
    }

    @Test
    fun `15 day reference tomorrow morning`() {
        val draft = parseSuccess("Send invoice tomorrow morning")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalDate.of(2026, 12, 29), zdt.toLocalDate())
        assertEquals(LocalTime.of(9, 0), zdt.toLocalTime())
        assertEquals("Send invoice", draft.title)
    }

    @Test
    fun `16 day reference day after tomorrow (بعد بكرة)`() {
        val draft = parseSuccess("تجديد الاشتراك بعد بكرة الساعة 11 الصبح")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalDate.of(2026, 12, 30), zdt.toLocalDate())
        assertEquals(LocalTime.of(11, 0), zdt.toLocalTime())
    }

    @Test
    fun `17 day reference next Thursday (يوم الخميس الجاي)`() {
        // Base is Monday Dec 28, 2026 -> Thursday is Dec 31, 2026
        val draft = parseSuccess("تسليم المشروع يوم الخميس الجاي العصر")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(DayOfWeek.THURSDAY, zdt.dayOfWeek)
        assertEquals(LocalDate.of(2026, 12, 31), zdt.toLocalDate())
        assertEquals(LocalTime.of(16, 0), zdt.toLocalTime())
    }

    @Test
    fun `18 day reference start of next week (أول الأسبوع الجاي)`() {
        // Base is Monday Dec 28, 2026 -> Next Sunday is Jan 3, 2027
        val draft = parseSuccess("مراجعة الميزانية أول الأسبوع الجاي")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(DayOfWeek.SUNDAY, zdt.dayOfWeek)
        assertEquals(LocalDate.of(2027, 1, 3), zdt.toLocalDate())
        assertEquals(LocalTime.of(9, 0), zdt.toLocalTime())
    }

    @Test
    fun `19 implicit periods map to expected default hours`() {
        val noon = parseSuccess("صلاة الظهر").dueAt!!.atZone(cairoZone).toLocalTime()
        val maghrib = parseSuccess("اتصل بوالدي المغرب").dueAt!!.atZone(cairoZone).toLocalTime()
        val night = parseSuccess("مذاكرة الكورس بالليل").dueAt!!.atZone(cairoZone).toLocalTime()
        assertEquals(LocalTime.of(13, 0), noon)
        assertEquals(LocalTime.of(18, 0), maghrib)
        assertEquals(LocalTime.of(21, 0), night)
    }

    @Test
    fun `20 explicit pre-alert half hour before (قبلها بنص ساعة)`() {
        val draft = parseSuccess("ميعاد المطار بكرة الساعة 6 المغرب قبلها بنص ساعة")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalDate.of(2026, 12, 29), zdt.toLocalDate())
        assertEquals(LocalTime.of(18, 0), zdt.toLocalTime())
        assertEquals(30, draft.advanceMinutes)
    }

    @Test
    fun `21 explicit pre-alert 10 minutes before (قبلها بـ 10 دقايق)`() {
        val draft = parseSuccess("ميتنج التيم الساعة 3 العصر قبلها بـ 10 دقايق")
        assertEquals(10, draft.advanceMinutes)
        assertEquals(LocalTime.of(15, 0), draft.dueAt!!.atZone(cairoZone).toLocalTime())
    }

    @Test
    fun `22 code-switching Arabic and English with pre-alert`() {
        val draft = parseSuccess("فكرني أعمل call مع محمد tomorrow الساعة 4 قبلها بربع ساعة")
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(ReminderMode.SCHEDULED, draft.mode)
        assertEquals(LocalDate.of(2026, 12, 29), zdt.toLocalDate())
        assertEquals(LocalTime.of(16, 0), zdt.toLocalTime())
        assertEquals(15, draft.advanceMinutes)
        assertEquals("أعمل call مع محمد", draft.title)
    }

    @Test
    fun `23 past-time rollover at 4 PM for الساعة 3 schedules tomorrow 3 PM and flags rollover`() {
        val draft = parseSuccess("كلم مكتب المحاسبة الساعة 3", now = baseAfternoonNow)
        val zdt = draft.dueAt!!.atZone(cairoZone)
        assertEquals(LocalDate.of(2026, 12, 29), zdt.toLocalDate())
        assertEquals(LocalTime.of(15, 0), zdt.toLocalTime())
        assertTrue(draft.isPastTimeRollover)
    }

    @Test
    fun `24 recurrence daily (كل يوم and يوميا)`() {
        val d1 = parseSuccess("خد الفيتامينات كل يوم الساعة 9 الصبح")
        val d2 = parseSuccess("قراءة 10 صفحات يوميا بالليل")
        assertEquals(RecurrenceRule.Daily, d1.recurrence)
        assertEquals(RecurrenceRule.Daily, d2.recurrence)
        assertNotNull(d1.dueAt)
        assertNotNull(d2.dueAt)
    }

    @Test
    fun `25 recurrence hourly and specific weekday (كل جمعة)`() {
        val hourly = parseSuccess("اشرب مية كل ساعة")
        assertEquals(RecurrenceRule.Hourly, hourly.recurrence)
        assertEquals(ReminderMode.SCHEDULED, hourly.mode)

        val friday = parseSuccess("زيارة العيلة كل جمعة العصر")
        assertEquals(RecurrenceRule.Weekly(DayOfWeek.FRIDAY), friday.recurrence)
        val zdt = friday.dueAt!!.atZone(cairoZone)
        assertEquals(DayOfWeek.FRIDAY, zdt.dayOfWeek)
        assertEquals(LocalTime.of(16, 0), zdt.toLocalTime())
    }
}
