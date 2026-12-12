// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tvos.presenter

import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.action.BeginSeerrQuickConnectAction
import com.jellyscope.core.domain.action.CancelSeerrAuthenticationAction
import com.jellyscope.core.domain.action.CompleteSeerrQuickConnectAction
import com.jellyscope.core.domain.action.ConnectSeerrAction
import com.jellyscope.core.domain.action.DisconnectSeerrAction
import com.jellyscope.core.domain.action.ReconcileSeerrRequestAction
import com.jellyscope.core.domain.action.RequestSeerrMediaAction
import com.jellyscope.core.domain.action.RestoreSeerrConnectionAction
import com.jellyscope.core.domain.action.SetItemFavoriteAction
import com.jellyscope.core.domain.action.SetItemPlayedAction
import com.jellyscope.core.domain.action.SetLibrarySortAction
import com.jellyscope.core.domain.action.SetSavedLibraryViewAction
import com.jellyscope.core.domain.action.ValidateSeerrServiceAction
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.usecase.FindPersonsUseCase
import com.jellyscope.core.domain.usecase.GetContinueWatchingUseCase
import com.jellyscope.core.domain.usecase.GetFavoritesUseCase
import com.jellyscope.core.domain.usecase.GetItemDetailUseCase
import com.jellyscope.core.domain.usecase.GetLibraryFiltersUseCase
import com.jellyscope.core.domain.usecase.GetLibraryItemsUseCase
import com.jellyscope.core.domain.usecase.GetLibraryRecommendationSectionUseCase
import com.jellyscope.core.domain.usecase.GetLibrarySortUseCase
import com.jellyscope.core.domain.usecase.GetNextUpUseCase
import com.jellyscope.core.domain.usecase.GetPersonItemsPageUseCase
import com.jellyscope.core.domain.usecase.GetPersonUseCase
import com.jellyscope.core.domain.usecase.GetRecentlyAddedUseCase
import com.jellyscope.core.domain.usecase.GetRelatedItemsUseCase
import com.jellyscope.core.domain.usecase.GetRibbonItemsUseCase
import com.jellyscope.core.domain.usecase.GetSavedLibraryViewUseCase
import com.jellyscope.core.domain.usecase.GetSeasonEpisodesUseCase
import com.jellyscope.core.domain.usecase.GetSeerrCatalogUseCase
import com.jellyscope.core.domain.usecase.GetSeerrConnectionUseCase
import com.jellyscope.core.domain.usecase.GetSeerrDetailUseCase
import com.jellyscope.core.domain.usecase.GetSeerrRequestsUseCase
import com.jellyscope.core.domain.usecase.GetSeerrSimilarUseCase
import com.jellyscope.core.domain.usecase.GetSeriesSeasonsUseCase
import com.jellyscope.core.domain.usecase.GetUserLibrariesUseCase
import com.jellyscope.core.domain.usecase.ObserveRememberLastLibraryViewUseCase
import com.jellyscope.core.domain.usecase.ResolveSeerrLibraryItemUseCase
import com.jellyscope.core.domain.usecase.SearchLibraryUseCase
import com.jellyscope.core.domain.usecase.ValidateSeerrPublicationUseCase
import kotlinx.coroutines.flow.MutableStateFlow

/** Native screen factories for a single visit. Retained screens lose their work scope on exit. */
class TvDemoPresenters internal constructor(
    private val visit: DemoSession,
    private val dispatchers: TvosDispatchers,
) {
    private val session = visit.presentationSession
    private val media = visit.media
    private val seerr = visit.seerr
    private val imageUrls = JellyfinImageUrlBuilder()
    private val recents = MutableStateFlow(emptyList<String>())

    private fun <T : TvPresenter> T.forVisit(): T = apply { closeWhenVisitEnds(visit.isOpen) }

    fun homePresenter(): TvHomePresenter =
        TvHomePresenter(
            session = session,
            getContinueWatching = GetContinueWatchingUseCase(media),
            getNextUp = GetNextUpUseCase(media),
            getRecentlyAdded = GetRecentlyAddedUseCase(media),
            getFavorites = GetFavoritesUseCase(media),
            imageUrlBuilder = imageUrls,
            dispatchers = dispatchers,
        ).forVisit()

    fun homeViewAllPresenter(row: TvHomeRowKind): TvHomeViewAllPresenter =
        TvHomeViewAllPresenter(
            session = session,
            row = row,
            getRibbonItems = GetRibbonItemsUseCase(media),
            imageUrlBuilder = imageUrls,
            dispatchers = dispatchers,
            visitFavoriteIds = visit.favoriteIds,
        ).forVisit()

    fun librariesPresenter(): TvLibrariesPresenter =
        TvLibrariesPresenter(session, GetUserLibrariesUseCase(media), imageUrls, dispatchers).forVisit()

    fun libraryHubPresenter(library: TvLibraryTile): TvLibraryHubPresenter =
        TvLibraryHubPresenter(
            session = session,
            libraryId = library.id,
            collectionType = library.collectionType,
            getSavedLibraryView = GetSavedLibraryViewUseCase(visit.browsePreferences.views),
            observeRememberLastLibraryView = ObserveRememberLastLibraryViewUseCase(visit.browsePreferences.views),
            setSavedLibraryView = SetSavedLibraryViewAction(visit.browsePreferences.views),
            getLibraryRecommendationSection = GetLibraryRecommendationSectionUseCase(media),
            imageUrlBuilder = imageUrls,
            dispatchers = dispatchers,
        ).forVisit()

    fun libraryBrowsePresenter(library: TvLibraryTile): TvLibraryBrowsePresenter =
        TvLibraryBrowsePresenter(
            session = session,
            libraryId = library.id,
            collectionType = library.collectionType,
            getLibraryItems = GetLibraryItemsUseCase(media),
            getLibraryFilters = GetLibraryFiltersUseCase(media),
            getLibrarySort = GetLibrarySortUseCase(visit.browsePreferences.librarySort),
            setLibrarySort = SetLibrarySortAction(visit.browsePreferences.librarySort),
            imageUrlBuilder = imageUrls,
            dispatchers = dispatchers,
        ).forVisit()

    fun searchPresenter(): TvSearchPresenter =
        TvSearchPresenter(
            session = session,
            searchLibrary = SearchLibraryUseCase(media),
            findPersons = FindPersonsUseCase(media),
            getRecentSearches = null,
            addRecentSearch = null,
            clearRecentSearches = null,
            imageUrlBuilder = imageUrls,
            dispatchers = dispatchers,
            visitRecents = recents,
            visitFavoriteIds = visit.favoriteIds,
        ).forVisit()

    fun personPresenter(personId: String): TvPersonPresenter =
        TvPersonPresenter(
            session = session,
            personId = personId,
            getPerson = GetPersonUseCase(media),
            getPersonItemsPage = GetPersonItemsPageUseCase(media),
            imageUrlBuilder = imageUrls,
            dispatchers = dispatchers,
            visitFavoriteIds = visit.favoriteIds,
        ).forVisit()

    fun itemDetailPresenter(
        itemId: String,
        initialSeasonId: String?,
    ): TvItemDetailPresenter =
        TvItemDetailPresenter(
            session = session,
            itemId = itemId,
            initialSeasonId = initialSeasonId,
            getItemDetail = GetItemDetailUseCase(media),
            getSeriesSeasons = GetSeriesSeasonsUseCase(media),
            getSeasonEpisodes = GetSeasonEpisodesUseCase(media),
            getNextUp = GetNextUpUseCase(media),
            getRelatedItems = GetRelatedItemsUseCase(media),
            observePlaybackStopSettlement = null,
            setItemPlayed = SetItemPlayedAction(media),
            setItemFavorite = SetItemFavoriteAction(media),
            imageUrlBuilder = imageUrls,
            dispatchers = dispatchers,
        ).forVisit()

    fun seerrPresenter(): TvSeerrPresenter =
        TvSeerrPresenter(
            session = session,
            boundaryEpoch = visit.seerrOwner.boundaryEpoch,
            getConnection = GetSeerrConnectionUseCase(seerr),
            restoreConnection = RestoreSeerrConnectionAction(seerr),
            validateService = ValidateSeerrServiceAction(seerr),
            connect = ConnectSeerrAction(seerr),
            beginQuickConnect = BeginSeerrQuickConnectAction(seerr),
            completeQuickConnect = CompleteSeerrQuickConnectAction(seerr),
            cancelAuthentication = CancelSeerrAuthenticationAction(seerr),
            disconnect = DisconnectSeerrAction(seerr),
            getCatalog = GetSeerrCatalogUseCase(seerr),
            getRequests = GetSeerrRequestsUseCase(seerr),
            getDetail = GetSeerrDetailUseCase(seerr),
            getSimilar = GetSeerrSimilarUseCase(seerr),
            requestMedia = RequestSeerrMediaAction(seerr),
            reconcileRequest = ReconcileSeerrRequestAction(seerr),
            resolveLibraryItem = ResolveSeerrLibraryItemUseCase(seerr),
            validatePublication = ValidateSeerrPublicationUseCase(seerr),
            observeSessionState = null,
            dispatchers = dispatchers,
            visit = visit,
        ).forVisit()
}

internal fun List<TvMediaCard>.withVisitFavorites(favoriteIds: Set<String>): List<TvMediaCard> =
    map { card ->
        val favorite = card.id in favoriteIds
        if (favorite == card.isFavorite) card else card.copy(isFavorite = favorite)
    }
