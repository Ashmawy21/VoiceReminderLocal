package com.voicereminder.local.domain.parser

import com.voicereminder.local.domain.model.ParsedReminderDraft
import com.voicereminder.local.domain.model.RecurrenceRule
import com.voicereminder.local.domain.model.ReminderMode
import com.voicereminder.local.domain.result.AppResult
import com.voicereminder.local.domain.result.ReminderError
import com.voicereminder.local.domain.strategy.IntentParserStrategy
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/**
 * Phase 1 Default Local NLP Engine.
 *
 * Pure Kotlin deterministic + fuzzy parser supporting:
 * - Egyptian Arabic, MSA Arabic, English, and mixed code-switching
 * - Explicit clock times (12h/24h, fractions like "ونص", "وربع", "إلا ربع")
 * - Relative durations ("بعد 10 دقايق", "بعد ربع ساعة", "بعد ساعتين", "in 45 minutes")
 * - Day references ("النهاردة", "بكرة", "بعد بكرة", "يوم الخميس الجاي", "أول الأسبوع الجاي", "tomorrow morning")
 * - Implicit periods ("الصبح", "الظهر", "العصر", "المغرب", "بالليل")
 * - Pre-alert lead times ("قبلها بربع ساعة", "قبلها بنص ساعة", "10 minutes before")
 * - Recurrence ("كل ساعة", "كل يوم", "يوميا", "كل أسبوع", "كل جمعة")
 * - Untimed notes when no time/date/period/recurrence is mentioned
 * - Past-time rollover and past-advance-alert detection
 */
class RuleBasedSmartParserStrategy : IntentParserStrategy {

    override val parserName: String = "RuleBasedSmartParser (Local v1)"

    private enum class DayPeriod(val defaultHour: Int, val isPmBias: Boolean) {
        DAWN(5, false),       // الفجر
        MORNING(9, false),    // الصبح / صباحا / morning
        NOON(13, true),       // الظهر / noon / afternoon
        AFTERNOON(16, true),  // العصر
        MAGHRIB(18, true),    // المغرب
        NIGHT(21, true)       // بالليل / مساء / evening / tonight / night
    }

    override fun parse(
        rawText: String,
        now: Instant,
        zoneId: ZoneId,
        defaultAdvanceMinutes: Int
    ): AppResult<ParsedReminderDraft> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return AppResult.Failure(ReminderError.EmptyTranscript())
        }

        val nowZdt = now.atZone(zoneId)
        val workingSpans = mutableListOf<IntRange>()
        // Normalize digits & strip diacritics while preserving 1:1 length with normalized matching string
        val normalized = normalizeLengthPreserving(trimmed)

        // 1. Extract advance alert ("قبلها بـ ...", "10 minutes before")
        val advanceMatch = extractAdvanceMinutes(normalized)
        advanceMatch?.span?.let { workingSpans.add(it) }

        // 2. Extract recurrence ("كل يوم", "كل جمعة", "every week")
        val recurrenceMatch = extractRecurrence(normalized)
        recurrenceMatch?.span?.let { workingSpans.add(it) }

        // 3. Extract relative time ("بعد 10 دقايق", "بعد ربع ساعة", "in 45 minutes")
        val relativeMatch = extractRelativeDuration(normalized)
        relativeMatch?.span?.let { workingSpans.add(it) }

        // 4. Extract explicit clock time ("الساعة 5 بالليل", "الساعة 5 إلا ربع", "17:30", "at 8 pm")
        val clockMatch = if (relativeMatch == null) extractClockTime(normalized) else null
        clockMatch?.span?.let { workingSpans.add(it) }

        // 5. Extract day reference ("النهاردة", "بكرة", "بعد بكرة", "يوم الخميس الجاي", "أول الأسبوع الجاي", "tomorrow")
        val dayMatch = if (relativeMatch == null) extractDayReference(normalized, nowZdt.toLocalDate()) else null
        dayMatch?.span?.let { workingSpans.add(it) }

        // 6. Extract standalone period ("الصبح", "الظهر", "العصر", "المغرب", "بالليل", "morning", "tonight")
        val periodMatch = if (relativeMatch == null) {
            extractPeriod(normalized, excludedSpans = workingSpans)
        } else null
        periodMatch?.span?.let { workingSpans.add(it) }

        val recurrence = recurrenceMatch?.rule ?: RecurrenceRule.None

        // Determine if ANY temporal expression was found
        val hasTemporalSignal = relativeMatch != null ||
            clockMatch != null ||
            dayMatch != null ||
            periodMatch != null ||
            recurrence != RecurrenceRule.None

        val title = cleanTitle(trimmed, workingSpans)
        val finalTitle = title.ifBlank { trimmed }

        if (!hasTemporalSignal) {
            // IMPORTANT: Do NOT force a fake clock time when no time is mentioned!
            return AppResult.Success(
                ParsedReminderDraft(
                    title = finalTitle,
                    rawTranscript = trimmed,
                    mode = ReminderMode.UNTIMED_NOTE,
                    dueAt = null,
                    advanceMinutes = 0,
                    recurrence = RecurrenceRule.None,
                    isPastTimeRollover = false,
                    advanceSkippedBecausePast = false,
                    detectedTimeLabel = null
                )
            )
        }

        // Compute target ZonedDateTime
        var isRollover = false
        val targetZdt: ZonedDateTime = when {
            relativeMatch != null -> {
                nowZdt.plusMinutes(relativeMatch.minutes.toLong()).withSecond(0).withNano(0)
            }
            else -> {
                val baseDate: LocalDate = when {
                    dayMatch != null -> dayMatch.date
                    recurrence is RecurrenceRule.Weekly && recurrence.dayOfWeek != null -> {
                        nextWeekday(nowZdt.toLocalDate(), recurrence.dayOfWeek, forceNextWeek = false)
                    }
                    else -> nowZdt.toLocalDate()
                }

                val effectivePeriod = clockMatch?.period ?: periodMatch?.period
                val resolvedTime: LocalTime = when {
                    clockMatch != null -> resolveClockTime(
                        rawHour = clockMatch.hour,
                        minute = clockMatch.minute,
                        is24HourExplicit = clockMatch.is24Hour,
                        explicitPeriod = effectivePeriod,
                        explicitDateProvided = dayMatch != null,
                        nowZdt = nowZdt
                    )
                    effectivePeriod != null -> LocalTime.of(effectivePeriod.defaultHour, 0)
                    recurrence == RecurrenceRule.Hourly -> nowZdt.plusHours(1).toLocalTime().withMinute(0).withSecond(0).withNano(0)
                    else -> LocalTime.of(9, 0) // e.g., "بكرة" or "كل يوم" with no hour -> 09:00
                }

                var candidate = ZonedDateTime.of(baseDate, resolvedTime, zoneId)

                // Past-time rollover when no explicit future date was stated
                if (!candidate.isAfter(nowZdt)) {
                    if (dayMatch == null) {
                        candidate = when (recurrence) {
                            RecurrenceRule.Hourly -> nowZdt.plusHours(1).withSecond(0).withNano(0)
                            is RecurrenceRule.Weekly -> candidate.plusWeeks(1)
                            else -> candidate.plusDays(1)
                        }
                        isRollover = true
                    } else if (dayMatch.isToday && clockMatch != null && !clockMatch.is24Hour && effectivePeriod == null && clockMatch.hour in 1..11) {
                        val pmCandidate = candidate.plusHours(12)
                        if (pmCandidate.isAfter(nowZdt)) {
                            candidate = pmCandidate
                        }
                    }
                }
                candidate
            }
        }

        val dueInstant = targetZdt.toInstant()
        val chosenAdvance = advanceMatch?.minutes ?: defaultAdvanceMinutes.coerceAtLeast(0)
        val advanceSkipped = chosenAdvance > 0 && !dueInstant.minusSeconds(chosenAdvance * 60L).isAfter(now)

        return AppResult.Success(
            ParsedReminderDraft(
                title = finalTitle,
                rawTranscript = trimmed,
                mode = ReminderMode.SCHEDULED,
                dueAt = dueInstant,
                advanceMinutes = chosenAdvance,
                recurrence = recurrence,
                isPastTimeRollover = isRollover,
                advanceSkippedBecausePast = advanceSkipped,
                detectedTimeLabel = buildTimeLabel(targetZdt, isRollover)
            )
        )
    }

    private fun resolveClockTime(
        rawHour: Int,
        minute: Int,
        is24HourExplicit: Boolean,
        explicitPeriod: DayPeriod?,
        explicitDateProvided: Boolean,
        nowZdt: ZonedDateTime
    ): LocalTime {
        if (is24HourExplicit || rawHour > 12 || rawHour == 0) {
            return LocalTime.of(rawHour.coerceIn(0, 23), minute.coerceIn(0, 59))
        }

        val resolvedHour = when (explicitPeriod) {
            DayPeriod.DAWN, DayPeriod.MORNING -> if (rawHour == 12) 0 else rawHour
            DayPeriod.NOON -> if (rawHour == 12) 12 else if (rawHour in 1..5) rawHour + 12 else rawHour
            DayPeriod.AFTERNOON, DayPeriod.MAGHRIB, DayPeriod.NIGHT -> {
                if (rawHour == 12) 0 else rawHour + 12
            }
            null -> {
                // Ambiguous 1..12 hour with no AM/PM period
                if (rawHour in 1..6) {
                    // In everyday Egyptian/English speech, "الساعة 3" or "at 5" means PM (15:00/17:00)
                    // unless it's currently very early morning before that hour.
                    if (!explicitDateProvided && nowZdt.hour < rawHour) rawHour else rawHour + 12
                } else if (rawHour == 12) {
                    12
                } else {
                    // 7..11: prefer AM if still upcoming today (or explicit future date), else PM if upcoming
                    val amTime = LocalTime.of(rawHour, minute)
                    val pmTime = LocalTime.of(rawHour + 12, minute)
                    if (explicitDateProvided) {
                        rawHour
                    } else if (amTime.isAfter(nowZdt.toLocalTime())) {
                        rawHour
                    } else if (pmTime.isAfter(nowZdt.toLocalTime())) {
                        rawHour + 12
                    } else {
                        rawHour
                    }
                }
            }
        }
        return LocalTime.of(resolvedHour.coerceIn(0, 23), minute.coerceIn(0, 59))
    }

    // --- Extraction helpers ---

    private data class AdvanceMatch(val minutes: Int, val span: IntRange)
    private data class RecurrenceMatch(val rule: RecurrenceRule, val span: IntRange)
    private data class RelativeMatch(val minutes: Int, val span: IntRange)
    private data class ClockMatch(val hour: Int, val minute: Int, val is24Hour: Boolean, val period: DayPeriod?, val span: IntRange)
    private data class DayMatch(val date: LocalDate, val isToday: Boolean, val span: IntRange)
    private data class PeriodMatch(val period: DayPeriod, val span: IntRange)

    private fun extractAdvanceMinutes(text: String): AdvanceMatch? {
        // Arabic: "قبلها بـ 10 دقايق", "قبلها بربع ساعة", "قبلها بنص ساعة", "قبلها بساعة", "قبلها بساعتين"
        val arFractionRegex = Regex(
            "(?:قبلها|قبله|قبل الميعاد|قبل الموعد)\\s*(?:ب|بـ|ب )?\\s*(ربع ساعه|نص ساعه|نصف ساعه|تلت ساعه|ثلث ساعه|ساعه الا ربع|ساعه ونص|ساعه ونصف|ساعتين|ساعه|دقيقتين|دقيقه)"
        )
        arFractionRegex.find(text)?.let { match ->
            val mins = parseArabicDurationPhrase(match.groupValues[1])
            if (mins != null) return AdvanceMatch(mins, match.range)
        }

        val arNumRegex = Regex(
            "(?:قبلها|قبله|قبل الميعاد|قبل الموعد)\\s*(?:ب|بـ|ب )?\\s*(\\d+|واحد|واحده|اتنين|اثنين|تلاته|تلات|ثلاثه|ثلاث|اربعه|اربع|خمسه|خمس|سته|ست|سبعه|سبع|تمانيه|تمن|ثمانيه|تسعه|تسع|عشره|عشر|خمسطاشر|خمستاشر|عشرين|تلاتين|ثلاثين|اربعين|خمسين)\\s*(دقايق|دقائق|دقيقه|ساعات|ساعه)"
        )
        arNumRegex.find(text)?.let { match ->
            val num = ArabicNumberNormalizer.parseNumberToken(match.groupValues[1]) ?: return@let
            val unit = match.groupValues[2]
            val mins = if (unit.startsWith("ساع")) num * 60 else num
            return AdvanceMatch(mins, match.range)
        }

        // English: "10 minutes before", "15 mins before", "half an hour before", "an hour before"
        val enPhraseRegex = Regex(
            "(half an hour|a quarter hour|quarter hour|an hour|1 hour|\\d+\\s*(?:minutes?|mins?|hours?|hrs?))\\s*(?:before|earlier|prior)",
            RegexOption.IGNORE_CASE
        )
        enPhraseRegex.find(text)?.let { match ->
            val phrase = match.groupValues[1].lowercase().trim()
            val mins = parseEnglishDurationPhrase(phrase)
            if (mins != null) return AdvanceMatch(mins, match.range)
        }

        return null
    }

    private fun extractRecurrence(text: String): RecurrenceMatch? {
        // Specific weekday recurrence: "كل جمعة", "كل يوم خميس", "every friday"
        val arWeekdayRegex = Regex("(?:كل\\s+(?:يوم\\s+)?)(السبت|سبت|الاحد|احد|الحد|حد|الاتنين|اتنين|الاثنين|اثنين|التلات|تلات|الثلاثاء|ثلاثاء|الاربعاء|اربعاء|الاربع|اربع|الخميس|خميس|الجمعه|جمعه)")
        arWeekdayRegex.find(text)?.let { match ->
            val dow = parseArabicWeekday(match.groupValues[1])
            if (dow != null) return RecurrenceMatch(RecurrenceRule.Weekly(dow), match.range)
        }

        val enWeekdayRegex = Regex("\\bevery\\s+(saturday|sunday|monday|tuesday|wednesday|thursday|friday)\\b", RegexOption.IGNORE_CASE)
        enWeekdayRegex.find(text)?.let { match ->
            val dow = parseEnglishWeekday(match.groupValues[1])
            if (dow != null) return RecurrenceMatch(RecurrenceRule.Weekly(dow), match.range)
        }

        // Hourly
        Regex("(?:كل\\s+ساعه|\\bevery\\s+hour\\b|\\bhourly\\b)", RegexOption.IGNORE_CASE).find(text)?.let {
            return RecurrenceMatch(RecurrenceRule.Hourly, it.range)
        }

        // Daily
        Regex("(?:كل\\s+يوم|يوميا|\\bevery\\s+day\\b|\\bdaily\\b)", RegexOption.IGNORE_CASE).find(text)?.let {
            return RecurrenceMatch(RecurrenceRule.Daily, it.range)
        }

        // Weekly
        Regex("(?:كل\\s+اسبوع|اسبوعيا|\\bevery\\s+week\\b|\\bweekly\\b)", RegexOption.IGNORE_CASE).find(text)?.let {
            return RecurrenceMatch(RecurrenceRule.Weekly(null), it.range)
        }

        return null
    }

    private fun extractRelativeDuration(text: String): RelativeMatch? {
        // Arabic: "بعد ربع ساعة", "بعد نص ساعة", "بعد ساعتين", "بعد ساعة ونص"
        val arPhraseRegex = Regex(
            "(?:بعد|خلال|في خلال)\\s+(ساعه ونص|ساعه ونصف|ساعه وربع|ساعه الا ربع|ربع ساعه|نص ساعه|نصف ساعه|تلت ساعه|ثلث ساعه|ساعتين|ساعه|دقيقتين|دقيقه)"
        )
        arPhraseRegex.find(text)?.let { match ->
            val mins = parseArabicDurationPhrase(match.groupValues[1])
            if (mins != null) return RelativeMatch(mins, match.range)
        }

        // Arabic numeric: "بعد 10 دقايق", "بعد 3 ساعات"
        val arNumRegex = Regex(
            "(?:بعد|خلال|في خلال)\\s+(\\d+|واحد|واحده|اتنين|اثنين|تلاته|تلات|ثلاثه|ثلاث|اربعه|اربع|خمسه|خمس|سته|ست|سبعه|سبع|تمانيه|تمن|ثمانيه|تسعه|تسع|عشره|عشر|خمسطاشر|خمستاشر|عشرين|تلاتين|ثلاثين|اربعين|خمسين)\\s*(دقايق|دقائق|دقيقه|ساعات|ساعه)"
        )
        arNumRegex.find(text)?.let { match ->
            val num = ArabicNumberNormalizer.parseNumberToken(match.groupValues[1]) ?: return@let
            val unit = match.groupValues[2]
            val mins = if (unit.startsWith("ساع")) num * 60 else num
            return RelativeMatch(mins, match.range)
        }

        // English: "in 45 minutes", "in 2 hours", "in half an hour", "in an hour"
        val enRegex = Regex(
            "\\bin\\s+(half an hour|a quarter hour|quarter hour|an hour|a minute|\\d+\\s*(?:minutes?|mins?|hours?|hrs?))\\b",
            RegexOption.IGNORE_CASE
        )
        enRegex.find(text)?.let { match ->
            val mins = parseEnglishDurationPhrase(match.groupValues[1].lowercase().trim())
            if (mins != null) return RelativeMatch(mins, match.range)
        }

        return null
    }

    private fun extractClockTime(text: String): ClockMatch? {
        // 1. Arabic clock with "الساعة" / "الساعه" / "ساعة"
        val arClockRegex = Regex(
            "(?:الساعه|ساعه)\\s*(\\d{1,2})(?::(\\d{2}))?(?:\\s*(ونص|ونصف|وربع|وتلت|وثلث|الا ربع|الا تلت|الا ثلث|الا عشره|الا عشر دقايق|الا 10|الا خمسه|الا 5|و\\s*\\d{1,2}(?:\\s*دقايق| دقيقه)?))?(?:\\s*(الصبح|صباحا|الظهر|الضهر|ظهرا|العصر|المغرب|بالليل|بليل|الليل|مساء|الفجر|am|pm))?",
            RegexOption.IGNORE_CASE
        )
        arClockRegex.find(text)?.let { match ->
            var hour = match.groupValues[1].toIntOrNull() ?: return@let
            val colonMin = match.groupValues[2].toIntOrNull()
            val modifier = match.groupValues[3].trim()
            val periodStr = match.groupValues[4].trim()

            var minute = colonMin ?: 0
            if (colonMin == null && modifier.isNotEmpty()) {
                when {
                    modifier == "ونص" || modifier == "ونصف" -> minute = 30
                    modifier == "وربع" -> minute = 15
                    modifier == "وتلت" || modifier == "وثلث" -> minute = 20
                    modifier == "الا ربع" -> { hour = decrementHour12(hour); minute = 45 }
                    modifier == "الا تلت" || modifier == "الا ثلث" -> { hour = decrementHour12(hour); minute = 40 }
                    modifier == "الا عشره" || modifier == "الا عشر دقايق" || modifier == "الا 10" -> { hour = decrementHour12(hour); minute = 50 }
                    modifier == "الا خمسه" || modifier == "الا 5" -> { hour = decrementHour12(hour); minute = 55 }
                    modifier.startsWith("و") -> {
                        val m = Regex("\\d{1,2}").find(modifier)?.value?.toIntOrNull()
                        if (m != null && m in 0..59) minute = m
                    }
                }
            }

            val period = parsePeriodToken(periodStr)
            val is24h = hour > 12 || hour == 0 || (colonMin != null && period == null && hour >= 13)
            if (hour in 0..23 && minute in 0..59) {
                return ClockMatch(hour, minute, is24h, period, match.range)
            }
        }

        // 2. Digital 24h or 12h time with colon: "17:30", "at 8:30 pm", "09:15"
        val digitalRegex = Regex(
            "(?:\\bat\\s+)?(\\d{1,2}):(\\d{2})(?:\\s*(am|pm|الصبح|صباحا|الظهر|العصر|المغرب|بالليل|بليل|مساء))?\\b",
            RegexOption.IGNORE_CASE
        )
        digitalRegex.find(text)?.let { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].toIntOrNull() ?: return@let
            val period = parsePeriodToken(match.groupValues[3])
            val is24h = period == null && (hour > 12 || hour == 0 || match.groupValues[1].startsWith("0"))
            if (hour in 0..23 && minute in 0..59) {
                return ClockMatch(hour, minute, is24h, period, match.range)
            }
        }

        // 3. English "at 8 pm", "8pm", "at 5", "7 am"
        val enAmPmRegex = Regex(
            "(?:\\bat\\s+)?(\\d{1,2})\\s*(am|pm)\\b",
            RegexOption.IGNORE_CASE
        )
        enAmPmRegex.find(text)?.let { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@let
            val period = parsePeriodToken(match.groupValues[2])
            if (hour in 1..12) {
                return ClockMatch(hour, 0, is24Hour = false, period = period, span = match.range)
            }
        }

        val enAtHourRegex = Regex("\\bat\\s+(\\d{1,2})\\b", RegexOption.IGNORE_CASE)
        enAtHourRegex.find(text)?.let { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@let
            if (hour in 0..23) {
                return ClockMatch(hour, 0, is24Hour = hour > 12 || hour == 0, period = null, span = match.range)
            }
        }

        return null
    }

    private fun extractDayReference(text: String, today: LocalDate): DayMatch? {
        // Day after tomorrow
        Regex("(?:بعد\\s+بكره|بعد\\s+غد|\\bday\\s+after\\s+tomorrow\\b)", RegexOption.IGNORE_CASE).find(text)?.let {
            return DayMatch(today.plusDays(2), isToday = false, span = it.range)
        }

        // Tomorrow
        Regex("(?:بكره|غدا|\\btomorrow\\b)", RegexOption.IGNORE_CASE).find(text)?.let {
            return DayMatch(today.plusDays(1), isToday = false, span = it.range)
        }

        // Today / Tonight
        Regex("(?:النهارده|اليوم|\\btoday\\b)", RegexOption.IGNORE_CASE).find(text)?.let {
            return DayMatch(today, isToday = true, span = it.range)
        }

        // Start of next week: "أول الأسبوع الجاي" / "بداية الأسبوع الجاي" / "next week"
        Regex("(?:اول\\s+الاسبوع\\s+الجاي|بدايه\\s+الاسبوع\\s+الجاي|الاسبوع\\s+الجاي|\\bnext\\s+week\\b)", RegexOption.IGNORE_CASE).find(text)?.let {
            // In Egypt, the workweek starts on Sunday
            val nextSunday = today.with(TemporalAdjusters.next(DayOfWeek.SUNDAY))
            return DayMatch(nextSunday, isToday = false, span = it.range)
        }

        // Arabic weekday: "يوم الخميس الجاي", "الخميس الجاي", "يوم التلات"
        val arDayRegex = Regex(
            "(?:يوم\\s+)?(السبت|الاحد|الحد|الاتنين|الاثنين|التلات|الثلاثاء|الاربعاء|الاربع|الخميس|الجمعه)(?:\\s+(الجاي|القادم))?"
        )
        arDayRegex.find(text)?.let { match ->
            // Skip if preceded by "كل " (already handled as recurrence)
            val prefixStart = (match.range.first - 4).coerceAtLeast(0)
            val prefix = text.substring(prefixStart, match.range.first)
            if (!prefix.contains("كل")) {
                val dow = parseArabicWeekday(match.groupValues[1])
                if (dow != null) {
                    val forceNext = match.groupValues[2].isNotBlank()
                    val date = nextWeekday(today, dow, forceNextWeek = forceNext)
                    return DayMatch(date, isToday = date == today, span = match.range)
                }
            }
        }

        // English weekday: "next Thursday", "on Friday"
        val enDayRegex = Regex(
            "(?:\\b(next|on|this)\\s+)?\\b(saturday|sunday|monday|tuesday|wednesday|thursday|friday)\\b",
            RegexOption.IGNORE_CASE
        )
        enDayRegex.find(text)?.let { match ->
            val prefixStart = (match.range.first - 6).coerceAtLeast(0)
            val prefix = text.substring(prefixStart, match.range.first).lowercase()
            if (!prefix.contains("every")) {
                val dow = parseEnglishWeekday(match.groupValues[2])
                if (dow != null) {
                    val forceNext = match.groupValues[1].equals("next", ignoreCase = true)
                    val date = nextWeekday(today, dow, forceNextWeek = forceNext)
                    return DayMatch(date, isToday = date == today, span = match.range)
                }
            }
        }

        return null
    }

    private fun extractPeriod(text: String, excludedSpans: List<IntRange>): PeriodMatch? {
        val periodRegex = Regex(
            "(?:الصبح|صباحا|الظهر|الضهر|ظهرا|العصر|المغرب|بالليل|بليل|الليل|مساء|الفجر|\\bmorning\\b|\\bafternoon\\b|\\bnoon\\b|\\bevening\\b|\\btonight\\b|\\bnight\\b)",
            RegexOption.IGNORE_CASE
        )
        for (match in periodRegex.findAll(text)) {
            val overlaps = excludedSpans.any { it.first <= match.range.last && match.range.first <= it.last }
            if (!overlaps) {
                val period = parsePeriodToken(match.value)
                if (period != null) {
                    return PeriodMatch(period, match.range)
                }
            }
        }
        return null
    }

    private fun parsePeriodToken(raw: String): DayPeriod? {
        return when (raw.lowercase().trim()) {
            "الفجر" -> DayPeriod.DAWN
            "الصبح", "صباحا", "morning", "am" -> DayPeriod.MORNING
            "الظهر", "الضهر", "ظهرا", "noon", "afternoon" -> DayPeriod.NOON
            "العصر" -> DayPeriod.AFTERNOON
            "المغرب" -> DayPeriod.MAGHRIB
            "بالليل", "بليل", "الليل", "مساء", "evening", "tonight", "night", "pm" -> DayPeriod.NIGHT
            else -> null
        }
    }

    private fun parseArabicDurationPhrase(phrase: String): Int? = when (phrase.trim()) {
        "دقيقه" -> 1
        "دقيقتين" -> 2
        "ربع ساعه" -> 15
        "تلت ساعه", "ثلث ساعه" -> 20
        "نص ساعه", "نصف ساعه" -> 30
        "ساعه الا ربع" -> 45
        "ساعه" -> 60
        "ساعه وربع" -> 75
        "ساعه ونص", "ساعه ونصف" -> 90
        "ساعتين" -> 120
        else -> null
    }

    private fun parseEnglishDurationPhrase(phrase: String): Int? {
        return when {
            phrase == "a minute" -> 1
            phrase == "a quarter hour" || phrase == "quarter hour" -> 15
            phrase == "half an hour" -> 30
            phrase == "an hour" || phrase == "1 hour" -> 60
            else -> {
                val m = Regex("(\\d+)\\s*(minutes?|mins?|hours?|hrs?)").find(phrase) ?: return null
                val value = m.groupValues[1].toIntOrNull() ?: return null
                val unit = m.groupValues[2]
                if (unit.startsWith("h")) value * 60 else value
            }
        }
    }

    private fun parseArabicWeekday(token: String): DayOfWeek? = when (token.trim()) {
        "السبت", "سبت" -> DayOfWeek.SATURDAY
        "الاحد", "احد", "الحد", "حد" -> DayOfWeek.SUNDAY
        "الاتنين", "اتنين", "الاثنين", "اثنين" -> DayOfWeek.MONDAY
        "التلات", "تلات", "الثلاثاء", "ثلاثاء" -> DayOfWeek.TUESDAY
        "الاربعاء", "اربعاء", "الاربع", "اربع" -> DayOfWeek.WEDNESDAY
        "الخميس", "خميس" -> DayOfWeek.THURSDAY
        "الجمعه", "جمعه" -> DayOfWeek.FRIDAY
        else -> null
    }

    private fun parseEnglishWeekday(token: String): DayOfWeek? = when (token.lowercase().trim()) {
        "saturday" -> DayOfWeek.SATURDAY
        "sunday" -> DayOfWeek.SUNDAY
        "monday" -> DayOfWeek.MONDAY
        "tuesday" -> DayOfWeek.TUESDAY
        "wednesday" -> DayOfWeek.WEDNESDAY
        "thursday" -> DayOfWeek.THURSDAY
        "friday" -> DayOfWeek.FRIDAY
        else -> null
    }

    private fun nextWeekday(today: LocalDate, target: DayOfWeek, forceNextWeek: Boolean): LocalDate {
        return if (today.dayOfWeek == target) {
            if (forceNextWeek) today.plusWeeks(1) else today
        } else {
            today.with(TemporalAdjusters.next(target))
        }
    }

    private fun decrementHour12(hour: Int): Int = when {
        hour <= 1 -> 12
        else -> hour - 1
    }

    /**
     * Normalizes Arabic characters and digits while preserving exact character indices
     * so extracted regex spans can be cleanly removed from the original text.
     */
    private fun normalizeLengthPreserving(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            val mapped = when (ch) {
                '٠', '۰' -> '0'
                '١', '۱' -> '1'
                '٢', '۲' -> '2'
                '٣', '۳' -> '3'
                '٤', '۴' -> '4'
                '٥', '۵' -> '5'
                '٦', '۶' -> '6'
                '٧', '۷' -> '7'
                '٨', '۸' -> '8'
                '٩', '۹' -> '9'
                'أ', 'إ', 'آ' -> 'ا'
                'ى' -> 'ي'
                'ة' -> 'ه'
                // Replace diacritics/tatweel with space-neutral placeholder or keep char?
                // Keep exact length by mapping diacritics to empty only after span extraction;
                // here map tatweel 'ـ' to 'ـ' so length stays 1:1.
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun cleanTitle(original: String, spansToRemove: List<IntRange>): String {
        val chars = original.toCharArray()
        for (span in spansToRemove) {
            val start = span.first.coerceIn(0, chars.lastIndex)
            val end = span.last.coerceIn(0, chars.lastIndex)
            for (i in start..end) {
                chars[i] = ' '
            }
        }
        var cleaned = String(chars).replace(Regex("\\s+"), " ").trim()

        // Strip leading reminder filler phrases (Arabic + English)
        val leadingPrefixes = listOf(
            Regex("^(?:فكرني|فكرنى|ذكرني|ذكرنى|فكريني|فكرينى)\\s+(?:اني|إني|إني|ان|أن)?\\s*"),
            Regex("^(?:متنساش|ما تنساش|ماتنساش|لا تنسى|لا تنسي|افتكر|أفتكر|عايز افتكر|عايز أفتكر|محتاج افتكر|محتاج أفتكر)\\s+(?:اني|إني|ان|أن)?\\s*"),
            Regex("^(?:remind\\s+me\\s+to|remind\\s+me|don'?t\\s+forget\\s+to|remember\\s+to|please\\s+remind\\s+me\\s+to)\\s+", RegexOption.IGNORE_CASE)
        )
        for (prefix in leadingPrefixes) {
            cleaned = prefix.replace(cleaned, "").trim()
        }

        // Remove dangling connectors at start or end (e.g. "في", "على", "at", "on", "و", ",")
        cleaned = cleaned
            .replace(Regex("^(?:في|على|عن|ب|و|,|\\.|-)\\s+"), "")
            .replace(Regex("\\s+(?:في|على|و|at|on|in|,|\\.|-)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        return cleaned
    }

    private fun buildTimeLabel(zdt: ZonedDateTime, isRollover: Boolean): String {
        val hour = zdt.hour
        val min = zdt.minute
        val h12 = when {
            hour == 0 -> 12
            hour > 12 -> hour - 12
            else -> hour
        }
        val amPm = if (hour < 12) "AM" else "PM"
        val timeStr = String.format("%d:%02d %s", h12, min, amPm)
        return if (isRollover) "$timeStr (Tomorrow)" else timeStr
    }
}
