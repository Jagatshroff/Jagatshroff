package app.ascend.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ascend.core.network.ApiJson
import app.ascend.core.network.FieldError
import app.ascend.core.network.AscendApi
import app.ascend.core.network.OnboardingReview
import app.ascend.core.network.SaveSection
import app.ascend.core.network.apiCall
import app.ascend.core.network.failure
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement

data class OnboardingUi(
    val loading: Boolean = true,
    val loadError: String? = null,
    /** null means the review page. */
    val section: Section? = Section.Profile,
    val answers: Answers = Answers(),
    val saved: Set<Section> = emptySet(),
    val saving: Boolean = false,
    val problems: List<String> = emptyList(),
    val review: OnboardingReview? = null,
    val completing: Boolean = false,
    val completeError: String? = null,
) {
    val position: Int get() = section?.ordinal ?: Section.entries.size
    val progress: Float get() = position / Section.entries.size.toFloat()
}

@HiltViewModel
class OnboardingViewModel @Inject constructor(private val api: AscendApi) : ViewModel() {
    private val _ui = MutableStateFlow(OnboardingUi())
    val ui: StateFlow<OnboardingUi> = _ui.asStateFlow()

    init { load() }

    fun load() {
        _ui.update { it.copy(loading = true, loadError = null) }
        viewModelScope.launch {
            apiCall { api.onboarding() }.fold(
                onSuccess = { state ->
                    val raw = state.answers
                    val answers = Answers(
                        profile = raw.decode("profile", ProfileAnswers.serializer()) ?: ProfileAnswers(timeZone = ZoneId.systemDefault().id),
                        sleep = raw.decode("sleep", SleepAnswers.serializer()) ?: SleepAnswers(),
                        commitments = raw.decode("commitments", CommitmentsAnswers.serializer()) ?: CommitmentsAnswers(),
                        goals = raw.decode("goals", GoalsAnswers.serializer()) ?: GoalsAnswers(),
                        availability = raw.decode("availability", AvailabilityAnswers.serializer()) ?: AvailabilityAnswers(),
                        activities = raw.decode("activities", ActivitiesAnswers.serializer()) ?: ActivitiesAnswers(),
                        routineStyle = raw.decode("routine_style", RoutineStyleAnswers.serializer()) ?: RoutineStyleAnswers(),
                        challenges = raw.decode("challenges", ChallengesAnswers.serializer()) ?: ChallengesAnswers(),
                        notifications = raw.decode("notifications", NotificationsAnswers.serializer()) ?: NotificationsAnswers(),
                    )
                    val saved = Section.entries.filter { it.key in raw.keys }.toSet()
                    // Resume where the person left off.
                    val resume = if (state.currentStep == "review") null else Section.of(state.currentStep) ?: Section.Profile
                    _ui.update { it.copy(loading = false, answers = answers, saved = saved, section = resume) }
                    if (resume == null) review()
                },
                onFailure = { e -> _ui.update { it.copy(loading = false, loadError = e.failure.message) } },
            )
        }
    }

    fun edit(transform: Answers.() -> Answers) = _ui.update { it.copy(answers = it.answers.transform(), problems = emptyList()) }

    fun back() {
        val current = _ui.value.section
        val previous = if (current == null) Section.entries.last() else Section.entries.getOrNull(current.ordinal - 1)
        if (previous != null) _ui.update { it.copy(section = previous, problems = emptyList()) }
    }

    fun goTo(section: Section) = _ui.update { it.copy(section = section, problems = emptyList()) }

    /** Validates and saves the current section, then moves forward. */
    fun next() {
        val s = _ui.value
        val section = s.section ?: return
        val local = SectionCheck.problems(section, s.answers)
        if (local.isNotEmpty()) {
            _ui.update { it.copy(problems = local) }
            return
        }
        val following = Section.entries.getOrNull(section.ordinal + 1)
        _ui.update { it.copy(saving = true, problems = emptyList()) }
        viewModelScope.launch {
            val body = SaveSection(encode(section, s.answers), currentStep = following?.key ?: "review")
            apiCall { api.saveSection(section.key, body) }.fold(
                onSuccess = {
                    _ui.update { it.copy(saving = false, saved = it.saved + section, section = following) }
                    if (following == null) review()
                },
                onFailure = { e ->
                    val f = e.failure
                    _ui.update { it.copy(saving = false, problems = f.fields.map(FieldError::message).ifEmpty { listOf(f.message) }) }
                },
            )
        }
    }

    /** Skips an optional section without saving it. */
    fun skip() {
        val section = _ui.value.section ?: return
        if (section.required) return
        val following = Section.entries.getOrNull(section.ordinal + 1)
        _ui.update { it.copy(section = following, problems = emptyList()) }
        if (following == null) review()
    }

    private fun review() {
        viewModelScope.launch {
            apiCall { api.reviewOnboarding() }.onSuccess { r -> _ui.update { it.copy(review = r) } }
                .onFailure { e -> _ui.update { it.copy(completeError = e.failure.message) } }
        }
    }

    fun complete(onDone: () -> Unit) {
        if (_ui.value.completing) return
        _ui.update { it.copy(completing = true, completeError = null) }
        viewModelScope.launch {
            apiCall { api.completeOnboarding() }.fold(
                onSuccess = { onDone() },
                onFailure = { e ->
                    val f = e.failure
                    _ui.update { it.copy(completing = false, completeError = (listOf(f.message) + f.fields.map { x -> "${x.path}: ${x.message}" }).joinToString("\n")) }
                },
            )
        }
    }

    companion object {
        fun encode(section: Section, a: Answers): JsonElement = when (section) {
            Section.Profile -> ApiJson.encodeToJsonElement(ProfileAnswers.serializer(), a.profile.copy(displayName = a.profile.displayName.trim()))
            Section.Sleep -> ApiJson.encodeToJsonElement(
                SleepAnswers.serializer(),
                if (a.sleep.usualDays.size == 7) a.sleep.copy(alternate = null) else a.sleep.copy(alternate = a.sleep.alternate ?: SleepWindow()),
            )
            Section.Commitments -> ApiJson.encodeToJsonElement(CommitmentsAnswers.serializer(), a.commitments)
            Section.Goals -> ApiJson.encodeToJsonElement(GoalsAnswers.serializer(), a.goals)
            Section.Availability -> ApiJson.encodeToJsonElement(
                AvailabilityAnswers.serializer(),
                if (a.availability.varies) a.availability else a.availability.copy(perDayMinutes = null),
            )
            // Send the session length and count the steppers show, even when left untouched.
            Section.Activities -> ApiJson.encodeToJsonElement(
                ActivitiesAnswers.serializer(),
                ActivitiesAnswers(
                    a.activities.selected.map {
                        it.copy(
                            minutesPerSession = it.minutesPerSession ?: Activity.DEFAULT_MINUTES,
                            sessionsPerWeek = it.sessionsPerWeek ?: Activity.DEFAULT_PER_WEEK,
                        )
                    },
                ),
            )
            Section.RoutineStyle -> ApiJson.encodeToJsonElement(RoutineStyleAnswers.serializer(), a.routineStyle)
            Section.Challenges -> ApiJson.encodeToJsonElement(ChallengesAnswers.serializer(), a.challenges)
            Section.Notifications -> ApiJson.encodeToJsonElement(NotificationsAnswers.serializer(), a.notifications)
        }
    }
}

private fun <T> Map<String, JsonElement>.decode(key: String, serializer: KSerializer<T>): T? =
    this[key]?.let { runCatching { ApiJson.decodeFromJsonElement(serializer, it) }.getOrNull() }
