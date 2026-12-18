// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.seerr

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.action.BeginSeerrQuickConnectAction
import com.jellyscope.core.domain.action.CancelSeerrAuthenticationAction
import com.jellyscope.core.domain.action.CompleteSeerrQuickConnectAction
import com.jellyscope.core.domain.action.ConnectSeerrAction
import com.jellyscope.core.domain.action.DisconnectSeerrAction
import com.jellyscope.core.domain.action.ReconcileSeerrRequestAction
import com.jellyscope.core.domain.action.RequestSeerrMediaAction
import com.jellyscope.core.domain.action.RestoreSeerrConnectionAction
import com.jellyscope.core.domain.action.ValidateSeerrServiceAction
import com.jellyscope.core.domain.model.SeerrCatalog
import com.jellyscope.core.domain.model.SeerrConnection
import com.jellyscope.core.domain.model.SeerrConnectionPhase
import com.jellyscope.core.domain.model.SeerrError
import com.jellyscope.core.domain.model.SeerrLibraryItem
import com.jellyscope.core.domain.model.SeerrLoginMethod
import com.jellyscope.core.domain.model.SeerrMediaCard
import com.jellyscope.core.domain.model.SeerrMediaKey
import com.jellyscope.core.domain.model.SeerrOwner
import com.jellyscope.core.domain.model.SeerrPerson
import com.jellyscope.core.domain.model.SeerrPublicationToken
import com.jellyscope.core.domain.model.SeerrQuality
import com.jellyscope.core.domain.model.SeerrRequestIntent
import com.jellyscope.core.domain.model.SeerrResult
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.usecase.GetSeerrCatalogUseCase
import com.jellyscope.core.domain.usecase.GetSeerrConnectionUseCase
import com.jellyscope.core.domain.usecase.GetSeerrDetailUseCase
import com.jellyscope.core.domain.usecase.GetSeerrPersonUseCase
import com.jellyscope.core.domain.usecase.GetSeerrRequestsUseCase
import com.jellyscope.core.domain.usecase.GetSeerrSimilarUseCase
import com.jellyscope.core.domain.usecase.ObserveSessionStateUseCase
import com.jellyscope.core.domain.usecase.ResolveSeerrLibraryItemUseCase
import com.jellyscope.core.domain.usecase.ValidateSeerrPublicationUseCase
import com.jellyscope.ui.screen.person.PersonHeaderUi
import com.jellyscope.ui.screen.person.PersonUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SeerrViewModel(
    val owner: SeerrOwner,
    session: Session?,
    private val getConnection: GetSeerrConnectionUseCase,
    private val getCatalog: GetSeerrCatalogUseCase,
    private val getDetail: GetSeerrDetailUseCase,
    private val getSimilar: GetSeerrSimilarUseCase,
    private val getRequests: GetSeerrRequestsUseCase,
    private val getPerson: GetSeerrPersonUseCase,
    private val resolveLibraryItem: ResolveSeerrLibraryItemUseCase,
    private val validatePublication: ValidateSeerrPublicationUseCase,
    private val validateService: ValidateSeerrServiceAction,
    private val restoreConnection: RestoreSeerrConnectionAction,
    private val connect: ConnectSeerrAction,
    private val beginQuickConnect: BeginSeerrQuickConnectAction,
    private val completeQuickConnect: CompleteSeerrQuickConnectAction,
    private val cancelAuthentication: CancelSeerrAuthenticationAction,
    private val disconnect: DisconnectSeerrAction,
    private val requestMedia: RequestSeerrMediaAction,
    private val reconcileRequest: ReconcileSeerrRequestAction,
    private val observeSessionState: ObserveSessionStateUseCase?,
    private val visit: DemoSession?,
    private val presentationCurrent: (() -> Boolean)? = null,
    private val allowEmptyJellyfinPassword: Boolean = false,
) : ViewModel() {
    constructor(
        session: Session,
        boundaryEpoch: Long,
        getConnection: GetSeerrConnectionUseCase,
        getCatalog: GetSeerrCatalogUseCase,
        getDetail: GetSeerrDetailUseCase,
        getSimilar: GetSeerrSimilarUseCase,
        getRequests: GetSeerrRequestsUseCase,
        getPerson: GetSeerrPersonUseCase,
        resolveLibraryItem: ResolveSeerrLibraryItemUseCase,
        validatePublication: ValidateSeerrPublicationUseCase,
        validateService: ValidateSeerrServiceAction,
        restoreConnection: RestoreSeerrConnectionAction,
        connect: ConnectSeerrAction,
        beginQuickConnect: BeginSeerrQuickConnectAction,
        completeQuickConnect: CompleteSeerrQuickConnectAction,
        cancelAuthentication: CancelSeerrAuthenticationAction,
        disconnect: DisconnectSeerrAction,
        requestMedia: RequestSeerrMediaAction,
        reconcileRequest: ReconcileSeerrRequestAction,
        observeSessionState: ObserveSessionStateUseCase,
    ) : this(
        SeerrOwner(session.accountIdentity(), boundaryEpoch),
        session,
        getConnection,
        getCatalog,
        getDetail,
        getSimilar,
        getRequests,
        getPerson,
        resolveLibraryItem,
        validatePublication,
        validateService,
        restoreConnection,
        connect,
        beginQuickConnect,
        completeQuickConnect,
        cancelAuthentication,
        disconnect,
        requestMedia,
        reconcileRequest,
        observeSessionState,
        visit = null,
    )

    constructor(visit: DemoSession) : this(
        owner = visit.seerrOwner,
        session = visit.presentationSession,
        getConnection = GetSeerrConnectionUseCase(visit.seerr),
        getCatalog = GetSeerrCatalogUseCase(visit.seerr),
        getDetail = GetSeerrDetailUseCase(visit.seerr),
        getSimilar = GetSeerrSimilarUseCase(visit.seerr),
        getRequests = GetSeerrRequestsUseCase(visit.seerr),
        getPerson = GetSeerrPersonUseCase(visit.seerr),
        resolveLibraryItem = ResolveSeerrLibraryItemUseCase(visit.seerr),
        validatePublication = ValidateSeerrPublicationUseCase(visit.seerr),
        validateService = ValidateSeerrServiceAction(visit.seerr),
        restoreConnection = RestoreSeerrConnectionAction(visit.seerr),
        connect = ConnectSeerrAction(visit.seerr),
        beginQuickConnect = BeginSeerrQuickConnectAction(visit.seerr),
        completeQuickConnect = CompleteSeerrQuickConnectAction(visit.seerr),
        cancelAuthentication = CancelSeerrAuthenticationAction(visit.seerr),
        disconnect = DisconnectSeerrAction(visit.seerr),
        requestMedia = RequestSeerrMediaAction(visit.seerr),
        reconcileRequest = ReconcileSeerrRequestAction(visit.seerr),
        observeSessionState = null,
        visit = visit,
    )

    private val standalone = session == null
    private val mutableState =
        MutableStateFlow(
            SeerrUiState(
                restricted = session?.maxParentalRating != null,
                hideAvailable = visit?.requestInfo?.hideAvailableByDefault ?: true,
                connection = disconnectedUi(),
            ),
        )
    val state: StateFlow<SeerrUiState> = mutableState.asStateFlow()
    private val libraryChannel = Channel<SeerrLibraryEffect>(Channel.BUFFERED)
    val libraryEffects = libraryChannel.receiveAsFlow()
    private var token: SeerrPublicationToken?
        get() = state.value.connection.token
        set(value) {
            if (value != token) connection { it.copy(token = value) }
        }
    private var managementJob: Job? = null
    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var mutationJob: Job? = null
    private var libraryJob: Job? = null
    private var managementGeneration = 0L
    private var listGeneration = 0L
    private var detailGeneration = 0L
    private var effectSequence = 0L
    private var pendingEffect: Long? = null
    private var authToken: SeerrPublicationToken? = null
    private var relatedJob: Job? = null
    private var relatedRevision = 0L
    private var quickConnectGeneration: Long? = null
    private var visible = false
    private var entrySequence = 0L

    private data class HistoryEntry(
        val detail: SeerrDetailUi,
        val person: SeerrPersonUi? = null,
    )

    private val history = mutableListOf<HistoryEntry>()

    init {
        refreshPolicy()
        viewModelScope.launch {
            if (visit != null) {
                visit.isOpen.collect { applyPolicy(matches = it, restricted = false) }
            } else {
                requireNotNull(observeSessionState)().collect(::observePolicy)
            }
        }
        if (presentationCurrent == null && state.value.ownerValid) manage { getConnection(owner) }
    }

    fun accept(intent: SeerrIntent) {
        refreshPolicy()
        if (intent == SeerrIntent.Paused || intent == SeerrIntent.Disposed) {
            visible = false
            if (intent == SeerrIntent.Disposed && presentationCurrent != null) {
                cancelReads()
                mutationJob?.cancel()
                updateDetail {
                    if (it.reviewVisible || it.submitting || it.reconciling || it.loading) {
                        it.copy(
                            mutation = SeerrMutation.None,
                            reviewVisible = false,
                            reviewSeason = null,
                            admissionFresh = false,
                            loading = true,
                        )
                    } else {
                        it
                    }
                }
                if (authToken == null && managementJob?.isActive == true) {
                    managementGeneration++
                    managementJob?.cancel()
                    connection { disconnectedUi(it.credentialRevision + 1) }
                }
            } else {
                cancelRelated()
                cancelLibrary()
            }
            val quickConnectActive = state.value.connection.authenticating && quickConnectGeneration == managementGeneration
            if (intent == SeerrIntent.Disposed || !quickConnectActive) cancelAuth()
            return
        }
        if (!state.value.ownerValid || presentationCurrent?.invoke() == false) return
        if (visit != null && intent is SeerrIntent.ConnectionManagement) return
        if (state.value.person != null &&
            intent !is SeerrIntent.OpenCredit &&
            intent !is SeerrIntent.PersonFocused &&
            intent !is SeerrIntent.RememberPerson &&
            intent != SeerrIntent.RetryPerson &&
            intent != SeerrIntent.Back &&
            intent != SeerrIntent.Resumed &&
            intent !is SeerrIntent.SelectSection
        ) {
            return
        }
        when (intent) {
            is SeerrIntent.OpenPerson -> openPerson(intent.id)
            is SeerrIntent.OpenCredit -> openCredit(intent.id)
            SeerrIntent.RetryPerson -> loadPerson()
            is SeerrIntent.PersonFocused -> state.value.person?.let { reduce(SeerrChange.Person(it.copy(focusedId = intent.id))) }
            is SeerrIntent.RememberPerson ->
                state.value.person?.let {
                    reduce(SeerrChange.Person(it.copy(scroll = intent.scroll, movieScroll = intent.movies, seriesScroll = intent.series)))
                }
            SeerrIntent.Resumed -> {
                visible = true
                if (presentationCurrent != null && managementJob?.isActive != true) {
                    val screen = state.value
                    when {
                        token == null && screen.connection.error == null -> manage { getConnection(owner) }
                        screen.person?.loading == true && detailJob?.isActive != true -> loadPerson()
                        screen.person == null && screen.detail?.loading == true && detailJob?.isActive != true ->
                            loadDetail(
                                screen.detail.key,
                            )
                        screen.detail == null &&
                            screen.connected &&
                            !screen.feed.loaded &&
                            !screen.feed.loading &&
                            screen.feed.error == null &&
                            screen.section != SeerrSection.Connection -> loadFeed()
                    }
                }
                if (state.value.detail
                        ?.related
                        ?.phase == SeerrRelatedPhase.NotAttempted
                ) {
                    loadRelated()
                }
            }
            SeerrIntent.ToggleHideAvailable -> {
                if (state.value.section != SeerrSection.Discover ||
                    state.value.catalog == SeerrCatalog.Search ||
                    state.value.detail != null
                ) {
                    return
                }
                reduce(SeerrChange.HideAvailable(!state.value.hideAvailable))
                val feed = state.value.discover
                val rows = state.value.visibleRows(feed.rawRows)
                reduce(
                    SeerrChange.Feed(
                        SeerrSection.Discover,
                        feed.copy(
                            rows = rows,
                            appendWithoutGrowth = false,
                            scroll = SeerrScrollPosition(),
                            selectedId = null,
                            resetRevision =
                                feed.resetRevision + 1,
                        ),
                    ),
                )
                reduce(SeerrChange.Focus(rows.firstOrNull()?.id))
            }
            is SeerrIntent.RememberSeasonScroll -> updateDetail { it.copy(seasonScroll = intent.position) }
            is SeerrIntent.RememberCastScroll -> updateDetail { it.copy(castScroll = intent.position) }
            is SeerrIntent.OpenSimilar -> openSimilar(intent.id)
            SeerrIntent.RetrySimilar -> loadRelated()
            is SeerrIntent.RememberRelatedScroll -> updateDetail { it.copy(related = it.related.copy(scroll = intent.position)) }

            is SeerrIntent.SelectSection -> {
                if (state.value.detail?.submitting == true) return
                history.clear()
                cancelReads()
                if (state.value.section == SeerrSection.Connection) cancelAuth()
                reduce(SeerrChange.Section(intent.section))
                if (!state.value.feed.loaded) loadFeed()
            }
            is SeerrIntent.SelectCatalog -> {
                if (!catalogAllowed() || state.value.section != SeerrSection.Discover || intent.catalog == SeerrCatalog.Search) return
                cancelReads()
                reduce(SeerrChange.Catalog(intent.catalog))
                loadFeed()
            }
            is SeerrIntent.QueryChanged -> {
                if (!catalogAllowed() || state.value.section != SeerrSection.Search || state.value.detail != null) return
                cancelList()
                reduce(SeerrChange.Query(intent.text))
            }
            SeerrIntent.SubmitSearch -> {
                val query = state.value.query.trim()
                if (query.isEmpty() || !catalogAllowed() || state.value.detail?.submitting == true) return
                cancelReads()
                reduce(SeerrChange.Section(SeerrSection.Search))
                reduce(SeerrChange.Query(query))
                reduce(SeerrChange.Catalog(SeerrCatalog.Search, query))
                loadFeed()
            }
            SeerrIntent.ClearSearch -> {
                if (state.value.detail?.submitting == true) return
                cancelReads()
                reduce(SeerrChange.Query(""))
                reduce(SeerrChange.Section(SeerrSection.Search))
                reduce(SeerrChange.Catalog(SeerrCatalog.Search))
            }
            SeerrIntent.Refresh -> {
                val detail = state.value.detail
                if (detail != null) {
                    loadDetail(detail.key)
                } else if (!state.value.feed.loading) {
                    loadFeed()
                }
            }
            SeerrIntent.RetryFeed ->
                state.value.feed.failedOperation
                    ?.let(::loadFeed)
            SeerrIntent.LoadMore, SeerrIntent.LoadMoreAutomatically -> {
                val feed = state.value.feed
                if (feed.canLoadMore(automatic = intent == SeerrIntent.LoadMoreAutomatically)) {
                    val operation =
                        if (state.value.section == SeerrSection.Requests) {
                            SeerrFeedOperation.AppendRequests(feed.nextSkip)
                        } else {
                            SeerrFeedOperation.AppendCatalog(feed.page + 1)
                        }
                    loadFeed(operation)
                }
            }
            is SeerrIntent.OpenDetail -> openDetail(intent.row)
            SeerrIntent.Back -> back()
            is SeerrIntent.SelectQuality -> {
                val detail = state.value.detail ?: return
                if (!detail.selectionEnabled || intent.quality !in detail.requestQualities) return
                cancelLibrary()
                updateDetail {
                    it.copy(
                        quality = intent.quality,
                        selectedSeasons = emptySet(),
                        mutation = SeerrMutation.None,
                        error = null,
                        reviewVisible = false,
                        reviewSeason = null,
                        libraryPickerVisible = false,
                        qualityPickerVisible = false,
                        focusedId = "quality",
                        focusRevision =
                            it.focusRevision + 1,
                    )
                }
            }
            is SeerrIntent.ToggleSeason ->
                updateDetail {
                    val row = it.seasons.firstOrNull { row -> row.season.number == intent.number }
                    if (!it.reviewEnabled || row == null) {
                        it
                    } else if (!row.enabled) {
                        it.copy(reviewVisible = true, reviewSeason = intent.number, mutation = SeerrMutation.None)
                    } else {
                        it.copy(
                            selectedSeasons =
                                if (intent.number in
                                    it.selectedSeasons
                                ) {
                                    it.selectedSeasons - intent.number
                                } else {
                                    it.selectedSeasons + intent.number
                                },
                        )
                    }
                }
            SeerrIntent.ConfirmRequest ->
                updateDetail {
                    if (it.reviewEnabled) {
                        it.copy(
                            reviewVisible = true,
                            reviewSeason = null,
                            mutation =
                                if (it.canSubmit) {
                                    SeerrMutation.Confirming(SeerrRequestIntent(it.key, it.quality, it.selectedSeasonNumbers))
                                } else {
                                    SeerrMutation.None
                                },
                        )
                    } else {
                        it
                    }
                }
            SeerrIntent.SubmitRequest -> submit()
            SeerrIntent.ChooseQuality ->
                updateDetail {
                    if (it.selectionEnabled && it.requestQualities.size > 1) it.copy(qualityPickerVisible = true) else it
                }
            SeerrIntent.ChooseSeasons ->
                updateDetail {
                    if (!it.reviewVisible || !it.chooseSeasons || it.submitting) {
                        it
                    } else {
                        val target = it.seasons.firstOrNull { row -> row.enabled } ?: it.seasons.firstOrNull()
                        it.copy(
                            reviewVisible = false,
                            reviewSeason = null,
                            mutation = SeerrMutation.None,
                            focusedId = target?.let { row -> "season:${row.season.number}" } ?: "request",
                            focusRevision = it.focusRevision + 1,
                        )
                    }
                }
            SeerrIntent.Reconcile -> reconcile()
            SeerrIntent.OpenLibrary -> {
                val detail = state.value.detail ?: return
                if (detail.libraryQualities.size == 1) {
                    openLibrary(detail.libraryQualities.single())
                } else if (detail.libraryQualities.size > 1 && detail.reviewEnabled) {
                    updateDetail { it.copy(libraryPickerVisible = true) }
                }
            }
            is SeerrIntent.OpenLibraryQuality -> openLibrary(intent.quality)
            is SeerrIntent.UrlChanged -> {
                if (state.value.connection.busy || state.value.connected) return
                // A host with a guarded connection must validate edits against the original generation.
                if (presentationCurrent == null) token = null
                connection {
                    it.copy(
                        url = intent.text,
                        connection = SeerrConnection(SeerrConnectionPhase.Disconnected),
                        error = null,
                        credentialRevision =
                            it.credentialRevision + 1,
                    )
                }
            }
            is SeerrIntent.SelectLogin ->
                connection {
                    if (it.busy) it else it.copy(method = intent.method, credentialRevision = it.credentialRevision + 1, error = null)
                }
            SeerrIntent.ValidateService -> validate()
            is SeerrIntent.Login -> login(intent)
            SeerrIntent.BeginQuickConnect -> quickConnect()
            SeerrIntent.CancelAuthentication -> {
                if (authToken != null) {
                    cancelAuth()
                } else {
                    managementGeneration++
                    managementJob?.cancel()
                    connection {
                        it.copy(
                            busy = false,
                            authenticating = false,
                            quickConnect = null,
                            credentialRevision =
                                it.credentialRevision + 1,
                        )
                    }
                }
            }
            SeerrIntent.RestoreConnection -> {
                val captured = token
                manage { if (captured == null) restoreConnection(owner) else restoreConnection(captured) }
            }
            SeerrIntent.Disconnect -> {
                authToken = null
                val captured = token
                manage { if (captured == null) disconnect(owner) else disconnect(captured) }
            }
            is SeerrIntent.RememberScroll -> {
                if (intent.section != null && intent.section != state.value.section) return
                if (intent.detail) {
                    state.value.detail?.let { reduce(SeerrChange.Detail(it.copy(scroll = intent.position))) }
                } else {
                    reduce(SeerrChange.Feed(state.value.section, state.value.feed.copy(scroll = intent.position)))
                }
            }
            is SeerrIntent.Focused -> {
                reduce(SeerrChange.Focus(intent.id))
                if (state.value.detail == null && state.value.section != SeerrSection.Connection) {
                    reduce(SeerrChange.Feed(state.value.section, state.value.feed.copy(selectedId = intent.id)))
                }
                updateDetail { it.copy(focusedId = intent.id) }
            }
            SeerrIntent.Paused, SeerrIntent.Disposed -> Unit
        }
    }

    /** The collector calls this after receiving one effect, on Main, immediately before navigation. */
    suspend fun consumeLibraryEffect(
        effect: SeerrLibraryEffect,
        onOpenLibrary: (SeerrLibraryItem) -> Unit,
    ) {
        if (pendingEffect != effect.id) return
        pendingEffect = null
        // Keep Similar admission closed until publication and synchronous navigation finish.
        try {
            if (!catalogAllowed() ||
                effect.id != effectSequence ||
                effect.detailGeneration != detailGeneration ||
                state.value.detail?.key != effect.item.key
            ) {
                return
            }
            validatePublication.publish(effect.token) {
                if (catalogAllowed() &&
                    effect.id == effectSequence &&
                    effect.detailGeneration == detailGeneration &&
                    state.value.detail?.key == effect.item.key &&
                    token == effect.token
                ) {
                    onOpenLibrary(effect.item)
                }
            }
        } finally {
            if (
                effect.id == effectSequence &&
                effect.detailGeneration == detailGeneration &&
                state.value.detail?.key == effect.item.key
            ) {
                updateDetail { it.copy(resolvingLibrary = false) }
            }
        }
    }

    private fun reduce(change: SeerrChange) {
        if (change is SeerrChange.ClearContent || change is SeerrChange.Catalog) history.clear()
        mutableState.update { reduceSeerr(it, change) }
    }

    private fun disconnectedUi(
        revision: Long = 0,
        error: SeerrError? = null,
    ) = SeerrConnectionUi(
        credentialRevision = revision,
        managementAvailable = visit == null,
        allowEmptyJellyfinPassword = allowEmptyJellyfinPassword,
        error = error,
    )

    private fun connection(transform: (SeerrConnectionUi) -> SeerrConnectionUi) =
        reduce(SeerrChange.Connection(transform(state.value.connection)))

    private fun updateDetail(transform: (SeerrDetailUi) -> SeerrDetailUi) {
        state.value.detail?.let { reduce(SeerrChange.Detail(transform(it))) }
    }

    private fun catalogAllowed(): Boolean {
        if (presentationCurrent?.invoke() == false) return false
        if (visit != null) return visit.isOpen.value && state.value.ownerValid && state.value.connected
        val live = observeSessionState?.invoke()?.value ?: return false
        return state.value.ownerValid &&
            state.value.connected &&
            matchesOwner(live) &&
            !state.value.restricted &&
            (live as? SessionState.LoggedIn)?.session?.maxParentalRating == null
    }

    private fun matchesOwner(live: SessionState): Boolean =
        if (standalone) {
            live is SessionState.LoggedOut
        } else {
            live is SessionState.LoggedIn && live.boundaryEpoch == owner.boundaryEpoch && live.session.accountIdentity() == owner.account
        }

    private fun refreshPolicy() {
        if (visit != null) applyPolicy(visit.isOpen.value, false) else observePolicy(requireNotNull(observeSessionState)().value)
    }

    private fun observePolicy(live: SessionState) {
        val loggedIn = live as? SessionState.LoggedIn
        val matches = matchesOwner(live)
        applyPolicy(matches, loggedIn?.session?.maxParentalRating != null)
    }

    private fun applyPolicy(
        matches: Boolean,
        restricted: Boolean,
    ) {
        val valid = state.value.ownerValid && matches
        if (valid == state.value.ownerValid && restricted == state.value.restricted) return
        cancelReads()
        mutationJob?.cancel()
        val retainManagement = valid && presentationCurrent != null
        if (!retainManagement) cancelAuth()
        if (!valid) {
            managementGeneration++
            managementJob?.cancel()
            token = null
            connection { disconnectedUi(it.credentialRevision + 1) }
        }
        reduce(SeerrChange.Policy(valid, restricted))
        reduce(SeerrChange.ClearContent)
        if (!retainManagement) connection { it.copy(credentialRevision = it.credentialRevision + 1) }
        if (valid && !restricted) {
            if (presentationCurrent != null) {
                if (visible &&
                    presentationCurrent() &&
                    managementJob?.isActive != true &&
                    state.value.section != SeerrSection.Connection
                ) {
                    val captured = token
                    manage { if (captured == null) restoreConnection(owner) else restoreConnection(captured) }
                }
            } else if (catalogAllowed()) {
                loadFeed()
            }
        }
    }

    private fun cancelList() {
        listGeneration++
        listJob?.cancel()
        listJob = null
        val section = state.value.section
        val feed = state.value.feed
        if (feed.loading) {
            reduce(SeerrChange.Feed(section, feed.copy(loading = false, requestRevision = feed.requestRevision + 1)))
        }
    }

    private fun cancelReads() {
        cancelRelated()
        cancelList()
        detailGeneration++
        detailJob?.cancel()
        cancelLibrary()
    }

    private fun cancelLibrary() {
        // Independent of detail ownership: hiding Requests must not cancel its POST.
        effectSequence++
        libraryJob?.cancel()
        libraryJob = null
        pendingEffect = null
        while (libraryChannel.tryReceive().isSuccess) Unit
        if (state.value.detail?.resolvingLibrary == true) updateDetail { it.copy(resolvingLibrary = false) }
    }

    private fun applyConnection(value: SeerrConnection) {
        authToken = null
        connection {
            it.copy(
                connection = value,
                retryRestore = false,
                url = value.endpoint ?: it.url,
                busy = false,
                authenticating = false,
                quickConnect = null,
                error = null,
                credentialRevision = it.credentialRevision + 1,
            )
        }
        if (value.phase != SeerrConnectionPhase.Connected) {
            history.clear()
            cancelReads()
            reduce(SeerrChange.ClearContent)
        }
    }

    private suspend fun <T> publish(
        result: SeerrResult<T>,
        catalog: Boolean,
        current: () -> Boolean,
        failed: (SeerrError) -> Unit,
        success: (T) -> Unit,
    ) {
        if (!current() || !state.value.ownerValid || presentationCurrent?.invoke() == false) return
        if (catalog && presentationCurrent != null && !catalogAllowed()) return
        when (result) {
            is SeerrResult.Success ->
                validatePublication.publish(result.token, catalog) {
                    if (current() && state.value.ownerValid && (!catalog || catalogAllowed())) {
                        token = result.token
                        success(result.value)
                    }
                }
            is SeerrResult.Failure -> {
                val restoreFailed =
                    presentationCurrent != null &&
                        result.token == null &&
                        result.error in
                        setOf(
                            SeerrError.AuthenticationRequired,
                            SeerrError.PersistenceFailed,
                            SeerrError.VerificationUnavailable,
                            SeerrError.StaleOwner,
                        )
                if (result.error == SeerrError.StaleOwner || restoreFailed) {
                    authToken = null
                    cancelReads()
                    reduce(SeerrChange.ClearContent)
                    connection {
                        disconnectedUi(it.credentialRevision + 1, result.error.takeIf { restoreFailed }).copy(retryRestore = restoreFailed)
                    }
                    return
                }
                val replacement = result.token
                val snapshot = result.connection
                if (replacement != null && snapshot != null) {
                    // Launcher catalog failures can update management only while this owner still permits catalog access.
                    validatePublication.publish(replacement, catalog = catalog && presentationCurrent != null) {
                        if (current() && state.value.ownerValid) {
                            token = replacement
                            applyConnection(snapshot)
                            connection { it.copy(error = result.error) }
                        }
                    }
                }
                if (!current()) return
                val publicationToken = replacement ?: token
                if (publicationToken != null) {
                    validatePublication.publish(publicationToken, catalog) {
                        if (current() && state.value.ownerValid && (!catalog || catalogAllowed())) {
                            token = publicationToken
                            if (!catalog &&
                                presentationCurrent != null &&
                                snapshot == null &&
                                result.error == SeerrError.VerificationUnavailable
                            ) {
                                connection { ui ->
                                    val phase = if (ui.canDisconnect) SeerrConnectionPhase.VerificationRequired else ui.connection.phase
                                    ui.copy(connection = ui.connection.copy(phase = phase), retryRestore = true)
                                }
                            }
                            failed(result.error)
                        }
                    }
                } else if (!catalog && state.value.ownerValid) {
                    failed(result.error)
                }
            }
        }
    }

    private fun manage(operation: suspend () -> SeerrResult<SeerrConnection>) {
        cancelReads()
        reduce(SeerrChange.ClearContent)
        managementJob?.cancel()
        val generation = ++managementGeneration
        connection { it.copy(busy = true, error = null, quickConnect = null, credentialRevision = it.credentialRevision + 1) }
        managementJob =
            viewModelScope.launch {
                publish(operation(), false, { generation == managementGeneration }, { error ->
                    connection { it.copy(busy = false, authenticating = false, error = error) }
                }, ::applyConnection)
                if (generation == managementGeneration && catalogAllowed() && state.value.section != SeerrSection.Connection) loadFeed()
            }
    }

    private fun validate() {
        if (state.value.connection.busy) return
        cancelReads()
        reduce(SeerrChange.ClearContent)
        managementJob?.cancel()
        val generation = ++managementGeneration
        val captured = token
        val url = state.value.connection.url
        connection { it.copy(busy = true, error = null, credentialRevision = it.credentialRevision + 1) }
        managementJob =
            viewModelScope.launch {
                val result = if (captured == null) validateService(owner, url) else validateService(captured, url)
                publish(result, false, { generation == managementGeneration }, { error ->
                    connection { it.copy(busy = false, error = error) }
                }) { service ->
                    connection {
                        it.copy(
                            busy = false,
                            connection =
                                SeerrConnection(
                                    SeerrConnectionPhase.AwaitingLogin,
                                    endpoint = service.endpoint,
                                    service = service,
                                ),
                            method = if (service.jellyfinLoginEnabled) SeerrLoginMethod.Jellyfin else SeerrLoginMethod.Local,
                        )
                    }
                }
            }
    }

    private fun login(intent: SeerrIntent.Login) {
        val captured = token ?: return
        val connection = state.value.connection
        val service = connection.connection.service ?: return
        val allowed = if (connection.method == SeerrLoginMethod.Jellyfin) service.jellyfinLoginEnabled else service.localLoginEnabled
        if (!allowed || !connection.canLogin(intent.identifier, intent.password)) return
        authToken = captured
        this.connection { it.copy(authenticating = true) }
        manage { connect(captured, connection.method, intent.identifier.trim(), intent.password) }
    }

    private fun quickConnect() {
        val captured = token ?: return
        if (state.value.connection.busy ||
            state.value.connection.connection.service
                ?.quickConnectSupported != true
        ) {
            return
        }
        cancelReads()
        managementJob?.cancel()
        val generation = ++managementGeneration
        quickConnectGeneration = generation
        authToken = captured
        connection { it.copy(busy = true, authenticating = true, error = null, credentialRevision = it.credentialRevision + 1) }
        managementJob =
            viewModelScope.launch {
                var pollingToken: SeerrPublicationToken? = null
                publish(beginQuickConnect(captured), false, { generation == managementGeneration }, { error ->
                    connection { it.copy(busy = false, authenticating = false, error = error) }
                }) { code ->
                    pollingToken = token
                    authToken = token
                    connection { it.copy(quickConnect = code) }
                }
                val polling = pollingToken ?: return@launch
                publish(completeQuickConnect(polling), false, { generation == managementGeneration }, { error ->
                    connection { it.copy(busy = false, authenticating = false, quickConnect = null, error = error) }
                }, ::applyConnection)
            }
    }

    private fun cancelAuth() {
        val captured = authToken ?: return
        authToken = null
        managementJob?.cancel()
        val generation = ++managementGeneration
        connection { it.copy(busy = true, authenticating = false, quickConnect = null, credentialRevision = it.credentialRevision + 1) }
        // Cleanup must finish even when the retained ViewModel is being cleared.
        managementJob =
            viewModelScope.launch(NonCancellable) {
                val result = cancelAuthentication(captured)
                publish(result, false, {
                    generation == managementGeneration
                }, { error -> connection { it.copy(busy = false, error = error) } }, ::applyConnection)
            }
    }

    private fun loadFeed(operation: SeerrFeedOperation = SeerrFeedOperation.Refresh) {
        val captured = token ?: return
        if (!catalogAllowed() || state.value.section == SeerrSection.Connection || state.value.detail != null) return
        cancelList()
        val generation = listGeneration
        val section = state.value.section
        val previous = state.value.feed
        val catalog = if (section == SeerrSection.Search) SeerrCatalog.Search else state.value.catalog
        val query = if (section == SeerrSection.Search) state.value.submittedQuery else ""
        if (section == SeerrSection.Search && query.isBlank()) return
        val revision = previous.requestRevision + 1
        reduce(
            SeerrChange.Feed(
                section,
                previous.copy(loading = true, error = null, failedOperation = null, requestRevision = revision),
            ),
        )
        listJob =
            viewModelScope.launch {
                val current = {
                    generation == listGeneration &&
                        state.value.section == section &&
                        state.value.detail == null &&
                        (section != SeerrSection.Search || state.value.submittedQuery == query) &&
                        (section != SeerrSection.Discover || state.value.catalog == catalog)
                }
                val failed: (SeerrError) -> Unit = { error ->
                    val feed = state.value.feed.copy(loading = false, error = error, failedOperation = operation)
                    reduce(SeerrChange.Feed(section, feed))
                }

                suspend fun <T> complete(
                    result: SeerrResult<T>,
                    project: SeerrUiState.(T) -> SeerrFeedUi,
                ) {
                    val canPublish = { current() && (result is SeerrResult.Failure || token == captured) }
                    var filterChanged: Boolean
                    do {
                        filterChanged = false
                        val snapshot = state.value
                        val prepared: SeerrResult<SeerrFeedUi> =
                            when (result) {
                                is SeerrResult.Failure -> result
                                is SeerrResult.Success -> {
                                    if (!canPublish() || !catalogAllowed()) return
                                    val feed = withContext(Dispatchers.Default) { snapshot.project(result.value) }
                                    SeerrResult.Success(feed, result.token)
                                }
                            }
                        publish(prepared, true, canPublish, failed) { feed ->
                            val live = state.value.feed
                            // A Discover filter change resets the grid without cancelling the page request.
                            if (live.resetRevision != snapshot.feed.resetRevision) {
                                filterChanged = true
                            } else if (operation == SeerrFeedOperation.Refresh) {
                                reduce(SeerrChange.Focus(feed.rows.firstOrNull()?.id))
                                reduce(SeerrChange.Feed(section, feed))
                            } else {
                                reduce(SeerrChange.Feed(section, feed.copy(scroll = live.scroll, selectedId = live.selectedId)))
                            }
                        }
                    } while (filterChanged)
                }
                if (section == SeerrSection.Requests) {
                    val offset = (operation as? SeerrFeedOperation.AppendRequests)?.offset ?: 0
                    complete(getRequests(captured, offset)) { value ->
                        completeFeedPage(
                            operation,
                            value.items.map { SeerrRow(it.media, it.request) },
                            value.page,
                            value.totalPages,
                            value.nextSkip,
                        )
                    }
                } else {
                    val page = (operation as? SeerrFeedOperation.AppendCatalog)?.page ?: 1
                    complete(getCatalog(captured, catalog, page, query)) { value ->
                        completeFeedPage(operation, value.items.map { SeerrRow(it) }, value.page, value.totalPages, 0)
                    }
                }
            }
    }

    private fun openDetail(row: SeerrRow) {
        if (!catalogAllowed() ||
            state.value.detail != null ||
            state.value.feed.rows
                .none { it.id == row.id && it.media.key == row.media.key }
        ) {
            return
        }
        history.clear()
        cancelReads()
        reduce(SeerrChange.Feed(state.value.section, state.value.feed.copy(selectedId = row.id)))
        reduce(SeerrChange.Focus(null))
        reduce(SeerrChange.Detail(SeerrDetailUi(row.media.key, entryId = ++entrySequence, hasLibrary = !standalone)))
        loadDetail(row.media.key)
    }

    private fun loadDetail(
        key: SeerrMediaKey,
        retainedError: SeerrError? = null,
    ) {
        val captured = token ?: return
        if (!catalogAllowed() || state.value.detail?.submitting == true) return
        cancelReads()
        val generation = detailGeneration
        updateDetail { it.copy(loading = true, admissionFresh = false, error = retainedError, mutation = SeerrMutation.None) }
        detailJob =
            viewModelScope.launch {
                publish(getDetail(captured, key), true, { generation == detailGeneration && state.value.detail?.key == key }, { error ->
                    updateDetail { it.copy(loading = false, admissionFresh = false, error = error) }
                }) { detail ->
                    if (visit != null) {
                        reduce(SeerrChange.Feed(SeerrSection.Discover, state.value.discover.withMedia(detail.media)))
                        reduce(SeerrChange.Feed(SeerrSection.Search, state.value.search.withMedia(detail.media)))
                    } else if (presentationCurrent != null &&
                        state.value.section == SeerrSection.Requests &&
                        state.value.detail?.notice == SeerrNotice.Created
                    ) {
                        reduce(SeerrChange.Feed(SeerrSection.Requests, state.value.requests.withMedia(detail.media)))
                    }
                    updateDetail {
                        it.copy(
                            detail = detail,
                            loading = false,
                            error = retainedError,
                            admissionFresh = detail.media.key == key,
                            uncertain = detail.reconciliationRequired || state.value.connection.connection.unresolvedRequest != null,
                        )
                    }
                    val review = state.value.detail
                    if (review?.reviewVisible == true && review.reviewSeason == null) accept(SeerrIntent.ConfirmRequest)
                    if (state.value.detail
                            ?.related
                            ?.phase == SeerrRelatedPhase.NotAttempted
                    ) {
                        loadRelated()
                    }
                }
            }
    }

    private fun back() {
        if (state.value.section == SeerrSection.Connection && state.value.detail == null) {
            accept(SeerrIntent.SelectSection(SeerrSection.Discover))
            return
        }
        if (state.value.connection.authenticating) {
            cancelAuth()
            return
        }
        if (state.value.person != null) {
            cancelReads()
            reduce(SeerrChange.Person(null))
            val parent = state.value.detail ?: return
            reduce(SeerrChange.Focus(parent.focusedId))
            loadDetail(parent.key)
            return
        }
        val detail = state.value.detail ?: return
        if (detail.submitting) return
        if (detail.qualityPickerVisible) {
            updateDetail { it.copy(qualityPickerVisible = false, focusedId = "quality", focusRevision = it.focusRevision + 1) }
        } else if (detail.libraryPickerVisible) {
            updateDetail { it.copy(libraryPickerVisible = false, focusedId = "library", focusRevision = it.focusRevision + 1) }
        } else if (detail.reviewVisible) {
            val target =
                detail.reviewSeason?.let { number ->
                    val season =
                        detail.seasons.firstOrNull { it.season.number == number }
                            ?: detail.seasons.firstOrNull { it.season.number > number }
                            ?: detail.seasons.firstOrNull()
                    season?.let { "season:${it.season.number}" }
                } ?: "request"
            updateDetail {
                it.copy(
                    mutation = SeerrMutation.None,
                    reviewVisible = false,
                    reviewSeason = null,
                    focusedId = target,
                    focusRevision = it.focusRevision + 1,
                )
            }
            reduce(SeerrChange.Focus(target))
        } else {
            cancelReads()
            val parent = history.removeLastOrNull()
            if (parent == null) {
                reduce(SeerrChange.Detail(null))
                reduce(SeerrChange.Focus(state.value.feed.selectedId))
                if ((visit != null || presentationCurrent != null) &&
                    state.value.section == SeerrSection.Requests &&
                    !state.value.requests.loaded
                ) {
                    loadFeed()
                }
            } else {
                reduce(SeerrChange.Detail(parent.detail.copy(admissionFresh = false, loading = false)))
                reduce(SeerrChange.Person(parent.person))
                reduce(SeerrChange.Focus(parent.detail.focusedId))
                if (parent.person == null) loadDetail(parent.detail.key)
            }
        }
    }

    private fun submit() {
        val captured = token ?: return
        val detail = state.value.detail ?: return
        val intent = detail.confirmation ?: return
        if (!catalogAllowed() || !detail.reviewCanSubmit || detail.submitting || mutationJob?.isActive == true) return
        if (intent != SeerrRequestIntent(detail.key, detail.quality, detail.selectedSeasonNumbers)) return
        cancelRelated()
        val generation = detailGeneration
        cancelLibrary()
        updateDetail {
            it.copy(
                mutation = SeerrMutation.Submitting(intent, generation),
                admissionFresh = false,
                error = null,
                notice = null,
            )
        }
        mutationJob =
            viewModelScope.launch {
                publish(
                    requestMedia(
                        captured,
                        intent,
                    ),
                    true,
                    { generation == detailGeneration && state.value.detail?.key == intent.key },
                    { error ->
                        updateDetail {
                            it.copy(
                                admissionFresh = false,
                                mutation = SeerrMutation.None,
                                reviewVisible = true,
                                error = error,
                                uncertain =
                                    error == SeerrError.ReconciliationRequired || it.uncertain,
                            )
                        }
                    },
                ) { created ->
                    val requests = state.value.requests
                    val media = detail.detail?.media
                    if (presentationCurrent != null &&
                        state.value.section == SeerrSection.Requests &&
                        requests.loaded &&
                        media != null &&
                        media.key == created.request.key
                    ) {
                        // Replace a known request in its own slot or append the receipt. Only server pages advance nextSkip.
                        val row = SeerrRow(media, created.request)
                        val rows = requests.rawRows.toMutableList()
                        val index = rows.indexOfFirst { it.id == row.id }
                        if (index < 0) rows.add(row) else rows[index] = row
                        reduce(SeerrChange.Feed(SeerrSection.Requests, requests.copy(rawRows = rows, rows = rows)))
                    } else if (visit != null || presentationCurrent != null) {
                        reduce(SeerrChange.Feed(SeerrSection.Requests, requests.copy(loaded = false)))
                    }
                    updateDetail {
                        val snapshot = it.detail
                        val updated =
                            if (presentationCurrent != null && snapshot != null) {
                                snapshot.copy(
                                    requests =
                                        snapshot.requests.filterNot { row -> row.id == created.request.id } + created.request,
                                )
                            } else {
                                snapshot
                            }
                        it.copy(
                            detail = updated,
                            mutation = SeerrMutation.None,
                            reviewVisible = false,
                            reviewSeason = null,
                            notice = SeerrNotice.Created,
                        )
                    }
                    // Reads after proven creation are safe; the POST itself is never retried.
                }
                if (generation == detailGeneration) {
                    if (state.value.detail?.notice == SeerrNotice.Created) {
                        loadDetail(intent.key)
                    } else if (state.value.detail?.error == SeerrError.NoSeasonsAvailable) {
                        loadDetail(intent.key, SeerrError.NoSeasonsAvailable)
                    }
                }
            }
    }

    private fun reconcile() {
        val captured = token ?: return
        if (!catalogAllowed() ||
            state.value.detail == null ||
            state.value.detail?.loading == true ||
            state.value.detail?.reconciling == true ||
            state.value.detail?.submitting == true
        ) {
            return
        }
        cancelReads()
        val generation = detailGeneration
        updateDetail { it.copy(mutation = SeerrMutation.Reconciling(generation), admissionFresh = false, error = null) }
        detailJob =
            viewModelScope.launch {
                var reconciled = false
                publish(reconcileRequest(captured), true, { generation == detailGeneration }, { error ->
                    updateDetail { it.copy(mutation = SeerrMutation.None, admissionFresh = false, error = error, uncertain = true) }
                }) { detail ->
                    reconciled = !detail.reconciliationRequired
                    if (reconciled) connection { it.copy(connection = it.connection.copy(unresolvedRequest = null)) }
                    updateDetail {
                        // Reconciliation can return another title's unresolved request; never relabel it.
                        it.copy(
                            detail = if (it.key == detail.media.key) detail else it.detail,
                            admissionFresh = reconciled && it.key == detail.media.key,
                            uncertain = !reconciled,
                            mutation = SeerrMutation.None,
                            notice = if (reconciled) SeerrNotice.Reconciled else null,
                        )
                    }
                }
                if (reconciled && generation == detailGeneration) {
                    state.value.detail
                        ?.key
                        ?.let { loadDetail(it) }
                }
            }
    }

    private fun openLibrary(quality: SeerrQuality) {
        val captured = token ?: return
        val detail = state.value.detail ?: return
        if (!catalogAllowed() ||
            quality !in detail.libraryQualities ||
            detail.resolvingLibrary ||
            detail.submitting ||
            detail.loading ||
            detail.reconciling
        ) {
            return
        }
        cancelRelated()
        cancelLibrary()
        val generation = detailGeneration
        val effectId = effectSequence
        updateDetail { it.copy(resolvingLibrary = true, libraryPickerVisible = false, error = if (it.admissionFresh) null else it.error) }
        libraryJob =
            viewModelScope.launch {
                publish(resolveLibraryItem(captured, detail.key, quality), true, {
                    effectId == effectSequence &&
                        generation == detailGeneration &&
                        state.value.detail?.key == detail.key
                }, { error ->
                    updateDetail { it.copy(resolvingLibrary = false, error = error) }
                }) { item ->
                    val effect = SeerrLibraryEffect(effectId, token ?: captured, generation, item)
                    pendingEffect = effect.id
                    if (!libraryChannel.trySend(effect).isSuccess) {
                        pendingEffect = null
                        updateDetail { it.copy(resolvingLibrary = false) }
                    }
                }
            }
    }

    private fun cancelRelated() {
        relatedRevision++
        relatedJob?.cancel()
        relatedJob = null
        updateDetail {
            if (it.related.phase ==
                SeerrRelatedPhase.Loading
            ) {
                it.copy(related = it.related.copy(phase = SeerrRelatedPhase.Interrupted))
            } else {
                it
            }
        }
    }

    private fun loadRelated() {
        val captured = token ?: return
        val current = state.value.detail ?: return
        if (!visible ||
            pendingEffect != null ||
            !catalogAllowed() ||
            !current.relatedEnabled ||
            current.related.phase == SeerrRelatedPhase.Loading ||
            relatedJob?.isActive == true
        ) {
            return
        }
        val entry = current.entryId
        val revision = ++relatedRevision
        updateDetail { it.copy(related = it.related.copy(phase = SeerrRelatedPhase.Loading)) }
        relatedJob =
            viewModelScope.launch {
                val owns = { revision == relatedRevision && state.value.detail?.entryId == entry && token == captured }
                publish(getSimilar(captured, current.key), true, owns, {
                    updateDetail { it.copy(related = it.related.copy(phase = SeerrRelatedPhase.Error)) }
                }) { page ->
                    updateDetail {
                        it.copy(
                            related =
                                it.related.copy(
                                    phase = SeerrRelatedPhase.Ready,
                                    rows =
                                        page.items.map { media ->
                                            SeerrRow(media)
                                        },
                                ),
                        )
                    }
                }
            }
    }

    private fun openSimilar(id: String) {
        val current = state.value.detail ?: return
        if (!catalogAllowed() || !current.relatedEnabled) return
        val row = current.related.rows.firstOrNull { it.id == id } ?: return
        cancelReads()
        val snapshot = state.value.detail ?: return
        history.add(HistoryEntry(snapshot.copy(mutation = SeerrMutation.None, notice = null, admissionFresh = false)))
        reduce(SeerrChange.Detail(SeerrDetailUi(row.media.key, entryId = ++entrySequence, hasLibrary = !standalone)))
        reduce(SeerrChange.Focus(null))
        loadDetail(row.media.key)
    }

    private fun openPerson(id: Int) {
        val detail = state.value.detail ?: return
        if (!catalogAllowed() || !detail.relatedEnabled || detail.detail?.cast?.none { it.id == id } != false) return
        cancelReads()
        updateDetail { it.copy(admissionFresh = false) }
        reduce(SeerrChange.Person(SeerrPersonUi(id, ++entrySequence)))
        loadPerson()
    }

    private fun loadPerson() {
        val captured = token ?: return
        val person = state.value.person ?: return
        if (!catalogAllowed()) return
        cancelReads()
        val generation = detailGeneration
        reduce(SeerrChange.Person(person.copy(loading = true, error = null, presentation = PersonUiState.Loading)))
        detailJob =
            viewModelScope.launch {
                val result = getPerson(captured, person.id)
                val current = {
                    generation == detailGeneration &&
                        state.value.person?.entryId == person.entryId &&
                        (result is SeerrResult.Failure || token == captured)
                }
                val prepared: SeerrResult<SeerrPersonUi> =
                    when (result) {
                        is SeerrResult.Failure -> result
                        is SeerrResult.Success -> {
                            if (!current() || !catalogAllowed()) return@launch
                            SeerrResult.Success(person.withCredits(result.value), result.token)
                        }
                    }
                publish(
                    prepared,
                    true,
                    current,
                    { error ->
                        state.value.person?.let {
                            reduce(
                                SeerrChange.Person(it.copy(loading = false, error = error, presentation = PersonUiState.Error())),
                            )
                        }
                    },
                ) { content ->
                    state.value.person?.let { live ->
                        reduce(
                            SeerrChange.Person(
                                content.copy(
                                    focusedId = live.focusedId,
                                    scroll = live.scroll,
                                    movieScroll = live.movieScroll,
                                    seriesScroll = live.seriesScroll,
                                ),
                            ),
                        )
                    }
                }
            }
    }

    private suspend fun SeerrPersonUi.withCredits(value: SeerrPerson): SeerrPersonUi =
        withContext(Dispatchers.Default) {
            val credits = LinkedHashMap<String, SeerrMediaCard>(value.movies.size + value.series.size)

            fun rows(items: List<SeerrMediaCard>) =
                items.map { media ->
                    ensureActive()
                    val row = SeerrRow(media)
                    credits[row.id] = media
                    row
                }

            val movies = rows(value.movies)
            val series = rows(value.series)
            copy(
                person = value,
                movies = movies,
                series = series,
                credits = credits,
                presentation =
                    PersonUiState.Content(
                        movies.map { it.card },
                        series.map { it.card },
                        PersonHeaderUi(
                            "tmdb:${value.tmdbId}",
                            value.name,
                            value.biography,
                            seerrArtworkUrl(value.profileUrl),
                            null,
                        ),
                    ),
                loading = false,
                error = null,
            )
        }

    private fun openCredit(id: String) {
        val person = state.value.person ?: return
        val parent = state.value.detail ?: return
        if (!catalogAllowed() || person.loading || person.error != null) return
        val key = person.credits[id]?.key ?: return
        cancelReads()
        history.add(HistoryEntry(parent, person))
        reduce(SeerrChange.Person(null))
        reduce(SeerrChange.Detail(SeerrDetailUi(key, entryId = ++entrySequence, hasLibrary = !standalone)))
        reduce(SeerrChange.Focus(null))
        loadDetail(key)
    }

    override fun onCleared() {
        cancelRelated()
        history.clear()
        cancelLibrary()
        cancelAuth()
        libraryChannel.close()
        super.onCleared()
    }
}
