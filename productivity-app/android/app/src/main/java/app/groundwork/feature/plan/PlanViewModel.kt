package app.groundwork.feature.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.Plan
import app.groundwork.core.network.ProposalBody
import app.groundwork.core.network.ProposedActivity
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlanUi(
    val loading: Boolean = true,
    val generating: Boolean = false,
    val active: Plan? = null,
    val draft: Plan? = null,
    /** The draft's activities as edited on this screen; differs from [draft] until saved. */
    val editing: List<ProposedActivity> = emptyList(),
    val saving: Boolean = false,
    val approving: Boolean = false,
    val error: String? = null,
    val problems: List<String> = emptyList(),
) {
    val dirty: Boolean get() = draft != null && editing != draft.proposal.activities
}

@HiltViewModel
class PlanViewModel @Inject constructor(private val api: GroundworkApi) : ViewModel() {
    private val _ui = MutableStateFlow(PlanUi())
    val ui: StateFlow<PlanUi> = _ui.asStateFlow()

    fun load(generateIfMissing: Boolean) {
        _ui.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            apiCall { api.currentPlans() }.fold(
                onSuccess = { plans ->
                    _ui.update { it.copy(loading = false, active = plans.active, draft = plans.draft, editing = plans.draft?.proposal?.activities.orEmpty()) }
                    if (plans.draft == null && generateIfMissing) generate()
                },
                onFailure = { e -> _ui.update { it.copy(loading = false, error = e.failure.message) } },
            )
        }
    }

    fun generate() {
        if (_ui.value.generating) return
        _ui.update { it.copy(generating = true, error = null, problems = emptyList()) }
        viewModelScope.launch {
            apiCall { api.generatePlan() }.fold(
                onSuccess = { plan -> _ui.update { it.copy(generating = false, draft = plan, editing = plan.proposal.activities) } },
                onFailure = { e -> _ui.update { it.copy(generating = false, error = e.failure.message) } },
            )
        }
    }

    fun editActivity(ref: String, transform: ProposedActivity.() -> ProposedActivity) =
        _ui.update { s -> s.copy(editing = s.editing.map { if (it.ref == ref) it.transform() else it }, problems = emptyList()) }

    fun removeActivity(ref: String) = _ui.update { s -> s.copy(editing = s.editing.filterNot { it.ref == ref }, problems = emptyList()) }

    fun discardEdits() = _ui.update { s -> s.copy(editing = s.draft?.proposal?.activities.orEmpty(), problems = emptyList()) }

    /** Saves edits; the server checks them against sleep and commitments again. */
    fun save(then: (() -> Unit)? = null) {
        val s = _ui.value
        val draft = s.draft ?: return
        if (s.editing.isEmpty()) {
            _ui.update { it.copy(problems = listOf("Keep at least one activity in your plan.")) }
            return
        }
        // Tasks that belonged to a removed activity go with it.
        val refs = s.editing.map { it.ref }.toSet()
        val proposal = draft.proposal.copy(activities = s.editing, tasks = draft.proposal.tasks.filter { it.activityRef in refs })
        _ui.update { it.copy(saving = true, problems = emptyList()) }
        viewModelScope.launch {
            apiCall { api.editPlan(draft.id, ProposalBody(proposal)) }.fold(
                onSuccess = { plan ->
                    _ui.update { it.copy(saving = false, draft = plan, editing = plan.proposal.activities) }
                    then?.invoke()
                },
                onFailure = { e ->
                    val f = e.failure
                    _ui.update { it.copy(saving = false, problems = listOf(f.message) + f.fields.map { x -> x.message }) }
                },
            )
        }
    }

    fun approve(onApproved: () -> Unit) {
        if (_ui.value.dirty) return save { approve(onApproved) }
        val draft = _ui.value.draft ?: return
        _ui.update { it.copy(approving = true, problems = emptyList()) }
        viewModelScope.launch {
            apiCall { api.approvePlan(draft.id) }.fold(
                onSuccess = { onApproved() },
                onFailure = { e ->
                    val f = e.failure
                    _ui.update { it.copy(approving = false, problems = listOf(f.message) + f.fields.map { x -> x.message }) }
                },
            )
        }
    }
}
