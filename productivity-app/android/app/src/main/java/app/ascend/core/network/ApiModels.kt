package app.ascend.core.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/* Wire models for the Ascend API. Field names mirror the backend responses. */

@Serializable data class ApiErrorBody(val error: ApiErrorDetail)
@Serializable data class ApiErrorDetail(val code: String, val message: String, val details: List<FieldError> = emptyList())
@Serializable data class FieldError(val path: String? = null, val message: String)

// --- Me -------------------------------------------------------------------
@Serializable data class Me(val onboardingStatus: String, val hasActivePlan: Boolean, val profile: Profile? = null, val preferences: Preferences? = null)
@Serializable data class Profile(val displayName: String, val avatarUrl: String? = null, val timeZone: String, val ageRange: String? = null)
@Serializable data class Preferences(
    val theme: String = "system",
    val reduceMotion: Boolean = false,
    val remindTasks: Boolean = true,
    val remindRoutines: Boolean = true,
    val remindHabits: Boolean = true,
    val remindFocusEnd: Boolean = true,
    val quietHoursStart: String? = null,
    val quietHoursEnd: String? = null,
    val leaderboardVisible: Boolean = true,
)
@Serializable data class PreferencesPatch(
    val theme: String? = null,
    val reduceMotion: Boolean? = null,
    val remindTasks: Boolean? = null,
    val remindRoutines: Boolean? = null,
    val remindHabits: Boolean? = null,
    val remindFocusEnd: Boolean? = null,
    val leaderboardVisible: Boolean? = null,
)

// --- Onboarding -----------------------------------------------------------
@Serializable data class OnboardingState(val status: String? = null, val currentStep: String? = null, val version: Int = 0, val answers: Map<String, JsonElement> = emptyMap())
@Serializable data class SaveSection(val answers: JsonElement, val currentStep: String? = null)
@Serializable data class OnboardingReview(val ok: Boolean, val missingSections: List<String> = emptyList(), val errors: List<FieldError> = emptyList(), val warnings: List<String> = emptyList())

// --- Plans ----------------------------------------------------------------
@Serializable data class Plan(
    val id: String,
    val status: String,
    val title: String,
    val summary: String,
    val primaryGoal: String,
    val secondaryGoals: List<String> = emptyList(),
    val dailyAvailableMinutes: Int,
    val routineStyle: String,
    val source: String,
    val proposal: PlanProposal,
    val warnings: PlanWarnings = PlanWarnings(),
)
@Serializable data class PlanWarnings(val conflicts: List<PlanConflict> = emptyList(), val messages: List<String> = emptyList())
@Serializable data class PlanConflict(val day: Int, val requestedMinutes: Int = 0, val availableMinutes: Int = 0, val suggestedMinutes: Int = 0, val reason: String)
@Serializable data class PlanProposal(
    val title: String,
    val summary: String,
    val activities: List<ProposedActivity>,
    val tasks: List<ProposedTask> = emptyList(),
    val targets: List<JsonObject> = emptyList(),
    val milestones: List<JsonObject> = emptyList(),
)
@Serializable data class ProposedActivity(
    val ref: String,
    val activityKey: String,
    val name: String,
    val description: String,
    val startTime: String,
    val endTime: String,
    val days: List<Int>,
    val goalCategory: String? = null,
)
@Serializable data class ProposedTask(val title: String, val description: String, val activityRef: String, val estimatedMinutes: Int, val priority: String, val category: String)
@Serializable data class CurrentPlans(val active: Plan? = null, val draft: Plan? = null)
@Serializable data class ProposalBody(val proposal: PlanProposal)
@Serializable data class ApproveResult(val plan: Plan, val replacedPlanId: String? = null)

// --- Tasks ----------------------------------------------------------------
@Serializable data class TaskInstance(
    val id: String,
    val taskId: String,
    val date: String,
    val startTime: String? = null,
    val dueTime: String? = null,
    val status: String,
    val title: String,
    val description: String? = null,
    val category: String = "general",
    val priority: String = "medium",
    val estimatedMinutes: Int? = null,
    val recurring: Boolean = false,
    val rescheduledFrom: String? = null,
)
@Serializable data class TaskInstanceList(val items: List<TaskInstance>)
@Serializable data class CreateTask(
    val id: String,
    val title: String,
    val description: String? = null,
    val category: String = "general",
    val priority: String = "medium",
    val estimatedMinutes: Int? = null,
    val date: String,
    val startTime: String? = null,
    val dueTime: String? = null,
    val recurrence: Recurrence? = null,
)
@Serializable data class Recurrence(val freq: String, val days: List<Int>? = null, val until: String? = null)
@Serializable data class TaskDetail(val id: String, val title: String, val version: Int, val date: String, val priority: String, val category: String)
@Serializable data class UpdateTask(
    val expectedVersion: Int,
    val title: String? = null,
    val description: String? = null,
    val priority: String? = null,
    val category: String? = null,
    val date: String? = null,
    val startTime: String? = null,
)
@Serializable data class CompleteBody(val clientCompletedAt: String? = null)
@Serializable data class CompletionResult(val completion: Completion, val score: Score)
@Serializable data class Completion(val id: String, val pointsAwarded: Int, val ineligibleReason: String? = null, val alreadyCompleted: Boolean)
@Serializable data class Score(val scope: String, val points: Int, val rank: Int? = null)
@Serializable data class RescheduleBody(val date: String)

// --- Routines -------------------------------------------------------------
@Serializable data class RoutineDay(val date: String, val routines: List<Routine>)
@Serializable data class Routine(val id: String, val name: String, val description: String? = null, val fromPlan: Boolean = false, val activities: List<RoutineActivity> = emptyList())
@Serializable data class RoutineActivity(
    val id: String,
    val name: String,
    val description: String? = null,
    val startTime: String,
    val endTime: String,
    val durationMinutes: Int,
    val days: List<Int>,
    val scheduledOnDate: Boolean = true,
    val statusOnDate: String = "pending",
)
@Serializable data class LogStatus(val status: String)
@Serializable data class NewRoutine(val name: String, val description: String? = null)
@Serializable data class NewActivity(val name: String, val startTime: String, val endTime: String, val days: List<Int>, val description: String? = null)

// --- Habits ---------------------------------------------------------------
@Serializable data class HabitList(val date: String, val habits: List<Habit>)
@Serializable data class Habit(
    val id: String,
    val name: String,
    val description: String? = null,
    val category: String = "general",
    val measurement: String,
    val targetValue: Double,
    val targetUnit: String? = null,
    val frequency: HabitFrequency,
    val status: String,
    val startDate: String,
    val today: HabitToday? = null,
    val last30Days: HabitSummary? = null,
)
@Serializable data class HabitFrequency(val type: String, val days: List<Int>? = null, val count: Int? = null)
@Serializable data class HabitToday(val state: String, val log: HabitLog? = null)
@Serializable data class HabitLog(val date: String, val value: Double, val status: String)
@Serializable data class HabitSummary(
    val consistency: Double? = null,
    val done: Int,
    val scheduled: Int,
    val skipped: Int,
    val currentStreak: Int,
    val longestStreak: Int,
    val streakUnit: String,
)
@Serializable data class NewHabit(
    val id: String,
    val name: String,
    val measurement: String,
    val targetValue: Double = 1.0,
    val targetUnit: String? = null,
    val frequency: HabitFrequency,
    val category: String = "general",
)
@Serializable data class HabitLogBody(val value: Double? = null, val status: String? = null)

// --- Goals ----------------------------------------------------------------
@Serializable data class GoalList(val goals: List<Goal>)
@Serializable data class Goal(
    val id: String,
    val name: String,
    val description: String? = null,
    val category: String,
    val measurement: String,
    val targetValue: Double? = null,
    val currentValue: Double = 0.0,
    val unit: String? = null,
    val deadline: String? = null,
    val priority: String = "medium",
    val status: String,
    val progress: Double? = null,
    val overdue: Boolean = false,
    val milestones: List<Milestone> = emptyList(),
)
@Serializable data class Milestone(val id: String, val title: String, val targetDate: String? = null, val completedAt: String? = null)
@Serializable data class NewGoal(
    val id: String,
    val name: String,
    val category: String,
    val measurement: String,
    val targetValue: Double? = null,
    val unit: String? = null,
    val deadline: String? = null,
    val milestones: List<NewMilestone> = emptyList(),
)
@Serializable data class NewMilestone(val title: String, val targetDate: String? = null)
@Serializable data class MilestonePatch(val completed: Boolean)
@Serializable data class ProgressBody(val value: Double)

// --- Focus ----------------------------------------------------------------
@Serializable data class StartFocus(
    val clientSessionId: String,
    val mode: String,
    val enforcement: String,
    val plannedSeconds: Int,
    val startedAt: String,
    val taskInstanceId: String? = null,
    val blockedPackages: List<String> = emptyList(),
)
@Serializable data class FinishFocus(
    val status: String,
    val endedAt: String,
    val blockedAttempts: Int,
    val reflection: Int? = null,
    val events: List<FocusEvent> = emptyList(),
)
@Serializable data class FocusEvent(val type: String, val occurredAt: String, val packageName: String? = null)
@Serializable data class ReflectionBody(val reflection: Int)
@Serializable data class FocusSessionDto(val id: String, val clientSessionId: String, val status: String, val actualSeconds: Int? = null)
@Serializable data class FocusStats(
    val sessions: Int,
    val completed: Int,
    val endedEarly: Int,
    val completionRate: Double? = null,
    val focusMinutes: Int,
    val blockedAttempts: Int,
    val minutesByTimeOfDay: Map<String, Int> = emptyMap(),
    val perDay: List<DayMinutes> = emptyList(),
)
@Serializable data class DayMinutes(val date: String, val minutes: Int)

// --- Break the Cycle ------------------------------------------------------
@Serializable data class CycleGoalList(val goals: List<CycleGoal>)
@Serializable data class CycleGoal(
    val id: String,
    val label: String? = null,
    val approach: String,
    val dailyLimit: Int? = null,
    val startedOn: String,
    val status: String,
    val triggers: List<CycleTrigger> = emptyList(),
    val today: Map<String, Int> = emptyMap(),
)
@Serializable data class CycleTrigger(val id: String, val kind: String, val label: String? = null)
@Serializable data class NewCycleGoal(val label: String, val approach: String, val dailyLimit: Int? = null, val triggers: List<NewTrigger> = emptyList())
@Serializable data class NewTrigger(val kind: String, val label: String? = null)
@Serializable data class NewCycleLog(
    val id: String,
    val kind: String,
    val occurredAt: String,
    val intensity: Int? = null,
    val triggerIds: List<String> = emptyList(),
    val toolUsed: String? = null,
    val note: String? = null,
)
@Serializable data class CycleInsights(
    val urges: Int,
    val resisted: Int,
    val lapses: Int,
    val resistanceRate: Double? = null,
    val daysSinceLastLapse: Int? = null,
    val longestLapseFreeDays: Int,
    val messages: List<String> = emptyList(),
)

// --- Challenges, leaderboard, reports, dashboard ----------------------------
@Serializable data class ChallengeList(val challenges: List<Challenge>)
@Serializable data class Challenge(
    val id: String,
    val title: String,
    val description: String,
    val metric: String,
    val dailyTarget: Int,
    val durationDays: Int,
    val requiredDays: Int,
    val progress: ChallengeProgress? = null,
)
@Serializable data class ChallengeProgress(val startsOn: String, val endsOn: String, val qualifyingDays: Int, val requiredDays: Int, val daysLeft: Int, val state: String)

@Serializable data class Leaderboard(val scope: String = "all_time", val entries: List<LeaderboardEntry>, val total: Int = 0, val me: LeaderboardMe? = null)
@Serializable data class LeaderboardEntry(
    val rank: Int,
    val points: Int,
    val displayName: String,
    val avatarUrl: String? = null,
    val isCurrentUser: Boolean = false,
    val entryId: String? = null,
    val nameHidden: Boolean = false,
    val hiddenFromOthers: Boolean = false,
)
@Serializable data class ReportName(val entryId: String, val reason: String)
@Serializable data class LeaderboardMe(val points: Int, val rank: Int? = null, val visible: Boolean = true)

@Serializable data class Report(
    val period: String,
    val start: String,
    val end: String,
    val complete: Boolean,
    val tasks: ReportTasks,
    val routines: ReportRate,
    val habits: ReportHabits,
    val focus: FocusStats,
    val points: Int,
    val previous: ReportPrevious? = null,
    val insights: List<Insight> = emptyList(),
)
@Serializable data class ReportTasks(val planned: Int, val completed: Int, val skipped: Int = 0, val missed: Int = 0, val completionRate: Double? = null, val byWeekday: List<Int> = emptyList())
@Serializable data class ReportRate(val scheduled: Int, val completed: Int, val completionRate: Double? = null)
@Serializable data class ReportHabits(val scheduled: Int, val done: Int, val consistency: Double? = null)
@Serializable data class ReportPrevious(val taskCompletionRate: Double? = null, val routineCompletionRate: Double? = null, val habitConsistency: Double? = null, val focusMinutes: Int = 0)
@Serializable data class Insight(val kind: String, val text: String, val evidence: String, val confidence: String)

@Serializable data class Dashboard(
    val date: String,
    val tasks: Counts,
    val routines: RoutineCounts,
    val habits: HabitCounts,
    val focusMinutesToday: Int,
    val focusMinutesThisWeek: Int,
    val points: Int,
)
@Serializable data class Counts(val planned: Int, val completed: Int)
@Serializable data class RoutineCounts(val scheduled: Int, val completed: Int)
@Serializable data class HabitCounts(val scheduled: Int, val done: Int)

/** Premium as the server decides it. Never stored on the phone as proof of access. */
@Serializable data class PremiumStatus(
    val hasPremium: Boolean,
    val entitlementType: String? = null,
    val source: String? = null,
    val expiresAt: String? = null,
    val checkedAt: String? = null,
    /** The account's Google Play subscription, for showing its state. Access is [hasPremium] alone. */
    val subscription: PlaySubscription? = null,
)

/** state: pending, active, in_grace_period, on_hold, paused, canceled, expired, pending_purchase_canceled, revoked. */
@Serializable data class PlaySubscription(
    val state: String,
    val basePlanId: String,
    val autoRenewing: Boolean = false,
    val expiresAt: String? = null,
)

@Serializable data class BillingBasePlans(val monthly: String, val yearly: String)
@Serializable data class BillingConfig(
    val available: Boolean,
    val productId: String,
    val basePlans: BillingBasePlans,
    /** Passed to Google Play at checkout, so each purchase names the Ascend account it's for. */
    val obfuscatedAccountId: String,
)
@Serializable data class PlayPurchaseBody(val purchaseToken: String, val productId: String)
@Serializable data class VerifyResult(val outcome: String, val premium: PremiumStatus)
@Serializable data class RestoreBody(val purchases: List<PlayPurchaseBody>)
@Serializable data class RestoreResult(
    val found: Int,
    val restored: Int,
    val pending: Int = 0,
    val inactive: Int = 0,
    val otherAccount: Int = 0,
    val invalid: Int = 0,
    val unreachable: Int = 0,
    val premium: PremiumStatus,
)
@Serializable data class RedeemBody(val code: String)
@Serializable data class RedeemEntitlement(val type: String, val status: String, val expiresAt: String? = null)
@Serializable data class RedeemResult(
    val success: Boolean,
    val alreadyActive: Boolean = false,
    val entitlement: RedeemEntitlement,
    val premium: PremiumStatus,
)
