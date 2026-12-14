package app.ascend.core.network

import kotlinx.serialization.json.JsonElement
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** Retrofit description of the Ascend API. Identity comes only from the bearer token. */
interface AscendApi {
    @GET("v1/me") suspend fun me(): Me
    @PATCH("v1/me/preferences") suspend fun updatePreferences(@Body body: PreferencesPatch): Preferences
    @GET("v1/me/export") suspend fun export(): JsonElement
    @DELETE("v1/me") suspend fun deleteAccount()
    @GET("v1/premium/entitlement") suspend fun premium(): PremiumStatus
    @POST("v1/premium/redeem") suspend fun redeemCode(@Body body: RedeemBody): RedeemResult
    @GET("v1/billing/google/config") suspend fun billingConfig(): BillingConfig
    @POST("v1/billing/google/verify") suspend fun verifyPurchase(@Body body: PlayPurchaseBody): VerifyResult
    @POST("v1/billing/google/restore") suspend fun restorePurchases(@Body body: RestoreBody): RestoreResult

    @GET("v1/onboarding") suspend fun onboarding(): OnboardingState
    @PUT("v1/onboarding/sections/{section}") suspend fun saveSection(@Path("section") section: String, @Body body: SaveSection): JsonElement
    @POST("v1/onboarding/review") suspend fun reviewOnboarding(@Body body: Map<String, String> = emptyMap()): OnboardingReview
    @POST("v1/onboarding/complete") suspend fun completeOnboarding(@Body body: Map<String, String> = emptyMap()): JsonElement

    @POST("v1/plans/generate") suspend fun generatePlan(@Body body: Map<String, String> = emptyMap()): Plan
    @GET("v1/plans/current") suspend fun currentPlans(): CurrentPlans
    @PUT("v1/plans/{id}/proposal") suspend fun editPlan(@Path("id") id: String, @Body body: ProposalBody): Plan
    @POST("v1/plans/{id}/approve") suspend fun approvePlan(@Path("id") id: String, @Body body: Map<String, String> = emptyMap()): ApproveResult

    @GET("v1/dashboard") suspend fun dashboard(): Dashboard

    @GET("v1/task-instances") suspend fun taskInstances(
        @Query("from") from: String,
        @Query("to") to: String,
        @Query("q") query: String? = null,
        @Query("priority") priority: String? = null,
        @Query("status") status: String? = null,
    ): TaskInstanceList
    @GET("v1/task-instances/overdue") suspend fun overdue(): TaskInstanceList
    @POST("v1/tasks") suspend fun createTask(@Body body: CreateTask, @Header("Idempotency-Key") key: String): TaskDetail
    @PATCH("v1/tasks/{id}") suspend fun updateTask(@Path("id") id: String, @Body body: UpdateTask): TaskDetail
    @DELETE("v1/tasks/{id}") suspend fun deleteTask(@Path("id") id: String)
    @POST("v1/tasks/{id}/duplicate") suspend fun duplicateTask(@Path("id") id: String, @Body body: Map<String, String> = emptyMap()): TaskDetail
    @POST("v1/task-instances/{id}/complete") suspend fun completeInstance(@Path("id") id: String, @Body body: CompleteBody, @Header("Idempotency-Key") key: String): CompletionResult
    @POST("v1/task-instances/{id}/uncomplete") suspend fun uncompleteInstance(@Path("id") id: String, @Body body: Map<String, String> = emptyMap()): JsonElement
    @POST("v1/task-instances/{id}/skip") suspend fun skipInstance(@Path("id") id: String, @Body body: Map<String, String> = emptyMap()): JsonElement
    @POST("v1/task-instances/{id}/reschedule") suspend fun rescheduleInstance(@Path("id") id: String, @Body body: RescheduleBody): JsonElement

    @GET("v1/routines") suspend fun routines(@Query("date") date: String? = null): RoutineDay
    @POST("v1/routines") suspend fun createRoutine(@Body body: NewRoutine): JsonElement
    @DELETE("v1/routines/{id}") suspend fun deleteRoutine(@Path("id") id: String)
    @POST("v1/routines/{id}/activities") suspend fun addActivity(@Path("id") id: String, @Body body: NewActivity): JsonElement
    @DELETE("v1/routine-activities/{id}") suspend fun deleteActivity(@Path("id") id: String)
    @PUT("v1/routine-activities/{id}/logs/{date}") suspend fun logActivity(@Path("id") id: String, @Path("date") date: String, @Body body: LogStatus): JsonElement
    @DELETE("v1/routine-activities/{id}/logs/{date}") suspend fun clearActivityLog(@Path("id") id: String, @Path("date") date: String)

    @GET("v1/habits") suspend fun habits(): HabitList
    @POST("v1/habits") suspend fun createHabit(@Body body: NewHabit): Habit
    @POST("v1/habits/{id}/{action}") suspend fun habitAction(@Path("id") id: String, @Path("action") action: String, @Body body: Map<String, String> = emptyMap()): Habit
    @DELETE("v1/habits/{id}") suspend fun deleteHabit(@Path("id") id: String)
    @PUT("v1/habits/{id}/logs/{date}") suspend fun logHabit(@Path("id") id: String, @Path("date") date: String, @Body body: HabitLogBody): HabitLog
    @DELETE("v1/habits/{id}/logs/{date}") suspend fun clearHabitLog(@Path("id") id: String, @Path("date") date: String)

    @GET("v1/goals") suspend fun goals(): GoalList
    @POST("v1/goals") suspend fun createGoal(@Body body: NewGoal): Goal
    @POST("v1/goals/{id}/progress") suspend fun goalProgress(@Path("id") id: String, @Body body: ProgressBody): Goal
    @PATCH("v1/milestones/{id}") suspend fun updateMilestone(@Path("id") id: String, @Body body: MilestonePatch): Milestone
    @DELETE("v1/goals/{id}") suspend fun deleteGoal(@Path("id") id: String)

    @POST("v1/focus-sessions") suspend fun startFocus(@Body body: StartFocus): FocusSessionDto
    @POST("v1/focus-sessions/{id}/finish") suspend fun finishFocus(@Path("id") clientSessionId: String, @Body body: FinishFocus): FocusSessionDto
    @PATCH("v1/focus-sessions/{id}/reflection") suspend fun focusReflection(@Path("id") clientSessionId: String, @Body body: ReflectionBody): FocusSessionDto
    @GET("v1/focus/stats") suspend fun focusStats(@Query("from") from: String? = null, @Query("to") to: String? = null): FocusStats

    @GET("v1/behaviour/goals") suspend fun cycleGoals(): CycleGoalList
    @POST("v1/behaviour/goals") suspend fun createCycleGoal(@Body body: NewCycleGoal): CycleGoal
    @DELETE("v1/behaviour/goals/{id}") suspend fun deleteCycleGoal(@Path("id") id: String)
    @DELETE("v1/behaviour") suspend fun deleteAllCycleData()
    @POST("v1/behaviour/goals/{id}/logs") suspend fun logCycle(@Path("id") id: String, @Body body: NewCycleLog): JsonElement
    @GET("v1/behaviour/goals/{id}/insights") suspend fun cycleInsights(@Path("id") id: String, @Query("days") days: Int = 30): CycleInsights

    @GET("v1/challenges") suspend fun challenges(): ChallengeList
    @POST("v1/challenges/{id}/join") suspend fun joinChallenge(@Path("id") id: String, @Body body: Map<String, String> = emptyMap()): Challenge
    @POST("v1/challenges/{id}/leave") suspend fun leaveChallenge(@Path("id") id: String, @Body body: Map<String, String> = emptyMap())

    @POST("v1/leaderboard/reports") suspend fun reportName(@Body body: ReportName)
    @GET("v1/leaderboard") suspend fun leaderboard(@Query("limit") limit: Int = 50, @Query("offset") offset: Int = 0): Leaderboard
    @GET("v1/reports/{period}") suspend fun report(@Path("period") period: String, @Query("date") date: String? = null): Report
}
