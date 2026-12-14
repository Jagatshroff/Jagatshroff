package app.ascend.feature.onboarding

import kotlinx.serialization.Serializable

/*
 * Typed answers for each onboarding section. They mirror the backend's zod
 * schemas (backend/src/onboarding/schema.ts); the server validates them again.
 */

enum class Section(val key: String, val letter: String, val title: String, val required: Boolean) {
    Profile("profile", "A", "About you", true),
    Sleep("sleep", "B", "Sleep", true),
    Commitments("commitments", "C", "Fixed commitments", true),
    Goals("goals", "D", "Goals", true),
    Availability("availability", "E", "Free time", true),
    Activities("activities", "F", "Activities", true),
    RoutineStyle("routine_style", "G", "Routine style", true),
    Challenges("challenges", "H", "What gets in the way", false),
    Notifications("notifications", "I", "Reminders", false);

    companion object {
        fun of(key: String?): Section? = entries.firstOrNull { it.key == key }
    }
}

val AGE_RANGES = listOf("13-15", "16-17", "18-24", "25-34", "35-44", "45-54", "55+")

@Serializable data class ProfileAnswers(val displayName: String = "", val ageRange: String = "", val timeZone: String = "")

@Serializable data class SleepWindow(val wake: String = "07:00", val sleep: String = "23:00")
@Serializable data class SleepAnswers(
    val usual: SleepWindow = SleepWindow(),
    val usualDays: List<Int> = listOf(1, 2, 3, 4, 5),
    val alternate: SleepWindow? = SleepWindow("08:30", "23:30"),
    val sleepGoalHours: Double = 8.0,
)

val COMMITMENT_KINDS = linkedMapOf(
    "school" to "School", "college" to "College", "work" to "Work", "class" to "Class",
    "tuition" to "Tuition", "appointment" to "Appointment", "other" to "Other",
)

@Serializable data class Commitment(
    val name: String = "",
    val kind: String = "school",
    val start: String = "09:00",
    val end: String = "15:00",
    val days: List<Int> = listOf(1, 2, 3, 4, 5),
    val location: String? = null,
    val travelMinutes: Int = 0,
)
@Serializable data class CommitmentsAnswers(val items: List<Commitment> = emptyList())

val GOAL_CATEGORIES = linkedMapOf(
    "academics" to "Academics",
    "fitness" to "Fitness",
    "personal_development" to "Personal growth",
    "reading" to "Reading",
    "skill_development" to "Learning a skill",
    "career" to "Career",
    "creativity" to "Creativity",
    "productivity" to "Getting organised",
    "other" to "Something else",
)

@Serializable data class GoalChoice(val category: String, val label: String)
@Serializable data class GoalsAnswers(val selected: List<GoalChoice> = emptyList(), val primary: GoalChoice? = null)

val WINDOWS = linkedMapOf("morning" to "Morning", "afternoon" to "Afternoon", "evening" to "Evening", "night" to "Night")

@Serializable data class AvailabilityAnswers(
    val dailyMinutes: Int = 120,
    val preferredWindows: List<String> = listOf("evening"),
    val varies: Boolean = false,
    val perDayMinutes: Map<String, Int>? = null,
)

val ACTIVITY_KEYS = linkedMapOf(
    "studying" to "Studying",
    "exercise" to "Exercise",
    "reading" to "Reading",
    "skill" to "Practising a skill",
    "quiet_time" to "Quiet time",
    "project" to "A personal project",
    "custom" to "Something else",
)

@Serializable data class Activity(
    val key: String,
    val label: String,
    val goalCategory: String? = null,
    val minutesPerSession: Int? = null,
    val sessionsPerWeek: Int? = null,
) {
    companion object {
        /** What the steppers show before the person changes them, and what is then sent. */
        const val DEFAULT_MINUTES = 30
        const val DEFAULT_PER_WEEK = 3
    }
}
@Serializable data class ActivitiesAnswers(val selected: List<Activity> = emptyList())

@Serializable data class RoutineStyleAnswers(val feel: String = "moderate", val blocks: String = "mixed")

val CHALLENGE_AREAS = linkedMapOf(
    "consistency" to "Staying consistent",
    "procrastination" to "Procrastination",
    "focus" to "Keeping focus",
    "screen_time" to "Screen time",
    "sleep_schedule" to "Sleep schedule",
    "exercise" to "Exercising",
    "organisation" to "Staying organised",
)
@Serializable data class ChallengesAnswers(val areas: List<String> = emptyList())

@Serializable data class NotificationsAnswers(val tasks: Boolean = true, val routines: Boolean = true, val habits: Boolean = true, val focus: Boolean = true)

/** All answers being edited. Each section is saved to the server when the person moves on. */
data class Answers(
    val profile: ProfileAnswers = ProfileAnswers(),
    val sleep: SleepAnswers = SleepAnswers(),
    val commitments: CommitmentsAnswers = CommitmentsAnswers(),
    val goals: GoalsAnswers = GoalsAnswers(),
    val availability: AvailabilityAnswers = AvailabilityAnswers(),
    val activities: ActivitiesAnswers = ActivitiesAnswers(),
    val routineStyle: RoutineStyleAnswers = RoutineStyleAnswers(),
    val challenges: ChallengesAnswers = ChallengesAnswers(),
    val notifications: NotificationsAnswers = NotificationsAnswers(),
)

/** Client-side checks that mirror the most common server errors, so people get instant feedback. */
object SectionCheck {
    fun problems(section: Section, a: Answers): List<String> = buildList {
        when (section) {
            Section.Profile -> {
                if (a.profile.displayName.isBlank()) add("Tell us what to call you.")
                if (a.profile.ageRange !in AGE_RANGES) add("Choose your age range.")
            }
            Section.Sleep -> {
                if (a.sleep.usualDays.isEmpty()) add("Pick at least one day for your usual times.")
                if (a.sleep.usual.wake == a.sleep.usual.sleep) add("Wake and sleep times can't be the same.")
                if (a.sleep.usualDays.size < 7 && a.sleep.alternate?.let { it.wake == it.sleep } == true) add("Wake and sleep times can't be the same.")
            }
            Section.Commitments -> a.commitments.items.forEachIndexed { i, c ->
                val label = c.name.ifBlank { "Commitment ${i + 1}" }
                if (c.name.isBlank()) add("Give commitment ${i + 1} a name.")
                if (c.days.isEmpty()) add("$label: pick at least one day.")
                if (minutes(c.end) - minutes(c.start) < 10) add("$label: the end must be at least 10 minutes after the start.")
            }
            Section.Goals -> {
                if (a.goals.selected.isEmpty()) add("Choose at least one area to improve.")
                else if (a.goals.primary == null || a.goals.selected.none { it.matches(a.goals.primary) }) add("Choose your top priority.")
            }
            Section.Availability -> {
                if (a.availability.preferredWindows.isEmpty()) add("Choose at least one time of day.")
                if (a.availability.varies && a.availability.perDayMinutes.isNullOrEmpty()) add("Set your time for the days that differ.")
            }
            Section.Activities -> {
                if (a.activities.selected.isEmpty()) add("Choose at least one activity.")
                if (a.activities.selected.any { it.label.isBlank() }) add("Name each activity.")
            }
            else -> Unit
        }
    }

    fun minutes(time: String): Int = runCatching { time.substring(0, 2).toInt() * 60 + time.substring(3, 5).toInt() }.getOrDefault(0)
}

fun GoalChoice.matches(other: GoalChoice?) = other != null && category == other.category && label.equals(other.label, ignoreCase = true)
