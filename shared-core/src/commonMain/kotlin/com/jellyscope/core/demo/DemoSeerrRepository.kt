// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.data.repository.SeerrRepository
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.SeerrAvailability
import com.jellyscope.core.domain.model.SeerrCastMember
import com.jellyscope.core.domain.model.SeerrCatalog
import com.jellyscope.core.domain.model.SeerrCatalogPage
import com.jellyscope.core.domain.model.SeerrConnection
import com.jellyscope.core.domain.model.SeerrConnectionPhase
import com.jellyscope.core.domain.model.SeerrDetail
import com.jellyscope.core.domain.model.SeerrError
import com.jellyscope.core.domain.model.SeerrLibraryItem
import com.jellyscope.core.domain.model.SeerrLoginMethod
import com.jellyscope.core.domain.model.SeerrMediaCard
import com.jellyscope.core.domain.model.SeerrMediaKey
import com.jellyscope.core.domain.model.SeerrMediaType
import com.jellyscope.core.domain.model.SeerrOwner
import com.jellyscope.core.domain.model.SeerrPermissions
import com.jellyscope.core.domain.model.SeerrPerson
import com.jellyscope.core.domain.model.SeerrPublicationToken
import com.jellyscope.core.domain.model.SeerrQuality
import com.jellyscope.core.domain.model.SeerrQuota
import com.jellyscope.core.domain.model.SeerrQuotaKind
import com.jellyscope.core.domain.model.SeerrQuotas
import com.jellyscope.core.domain.model.SeerrRequestCreated
import com.jellyscope.core.domain.model.SeerrRequestEntry
import com.jellyscope.core.domain.model.SeerrRequestIntent
import com.jellyscope.core.domain.model.SeerrRequestOption
import com.jellyscope.core.domain.model.SeerrRequestStatus
import com.jellyscope.core.domain.model.SeerrRequestSummary
import com.jellyscope.core.domain.model.SeerrRequestsPage
import com.jellyscope.core.domain.model.SeerrResult
import com.jellyscope.core.domain.model.SeerrSeason
import com.jellyscope.core.domain.model.SeerrUser

/** The normal request presenters supply a reviewed intent. DemoRequests still admits and records it. */
internal class DemoSeerrRepository(
    private val visit: DemoSession,
    private val catalog: DemoCatalog,
) : SeerrRepository {
    private val lease = SeerrPublicationToken(visit.seerrOwner, 0)
    private val info = visit.requestInfo
    private val connection =
        SeerrConnection(
            phase = SeerrConnectionPhase.Connected,
            user =
                SeerrUser(
                    id = 1,
                    displayName = info.displayName,
                    permissions =
                        SeerrPermissions(
                            requestMovie = true,
                            requestTv = true,
                            requestMovie4k = false,
                            requestTv4k = false,
                            autoApproveMovie = !info.requiresApproval,
                            autoApproveTv = !info.requiresApproval,
                            autoApproveMovie4k = false,
                            autoApproveTv4k = false,
                        ),
                ),
        )
    private val quotas = SeerrQuotas(info.movieQuota.toQuota(), info.tvQuota.toQuota())

    private fun <T : Any> read(
        token: SeerrPublicationToken,
        missing: SeerrError = SeerrError.MetadataUnavailable,
        block: () -> T?,
    ): SeerrResult<T> {
        if (token != lease) return SeerrResult.Failure(SeerrError.StaleOwner)
        return visit.whileOpen {
            block()?.let { SeerrResult.Success(it, lease) } ?: SeerrResult.Failure(missing, lease)
        } ?: SeerrResult.Failure(SeerrError.StaleOwner)
    }

    override suspend fun connection(owner: SeerrOwner): SeerrResult<SeerrConnection> =
        if (owner == lease.owner) read(lease) { connection } else SeerrResult.Failure(SeerrError.StaleOwner)

    override suspend fun restore(owner: SeerrOwner) = connection(owner)

    override suspend fun catalog(
        token: SeerrPublicationToken,
        catalog: SeerrCatalog,
        page: Int,
        query: String,
    ) = read(token) {
        val number = page.coerceAtLeast(1)
        val prefix = visit.requestPage(catalog, query, hideAvailable = false, page = number)
        val offset = ((number - 1L) * this.catalog.pageSize).coerceAtMost(prefix.cards.size.toLong()).toInt()
        SeerrCatalogPage(prefix.cards.drop(offset).map { media(it.id) }, number, pages(prefix.total))
    }

    override suspend fun requests(
        token: SeerrPublicationToken,
        skip: Int,
    ) = read(token) {
        val history = visit.history()
        val offset = skip.coerceIn(0, history.size)
        val rows = history.drop(offset).take(catalog.pageSize).map { SeerrRequestEntry(it.summary(), media(it.card.id)) }
        SeerrRequestsPage(rows, offset / catalog.pageSize + 1, pages(history.size), history.size, offset + rows.size)
    }

    override suspend fun detail(
        token: SeerrPublicationToken,
        key: SeerrMediaKey,
    ) = read(token) {
        val entry = entry(key) ?: return@read null
        val options = visit.requestOptions(entry) ?: return@read null
        val media = media(entry.card.id)
        val requests = visit.history().filter { it.card.id == entry.card.id }.map { it.summary() }
        val blocked =
            when {
                options.canRequest -> null
                entry.available -> SeerrError.AlreadyAvailable
                requests.any { it.status != SeerrRequestStatus.Declined && it.status != SeerrRequestStatus.Completed } ->
                    SeerrError.AlreadyRequested
                else -> SeerrError.NoSeasonsAvailable
            }
        SeerrDetail(
            media = media,
            overview = entry.overview,
            backdropUrl = media.backdropUrl,
            seasons =
                options.seasons.map { season ->
                    SeerrSeason(
                        season.number,
                        season.title,
                        season.episodeCount,
                        availability(season.status),
                        SeerrAvailability.Unknown,
                        visit.artwork(season.artwork?.id)?.imageUrl,
                    )
                },
            requests = requests,
            quota = if (key.type == SeerrMediaType.Movie) quotas.movie else quotas.tv,
            standard =
                SeerrRequestOption(
                    quality = SeerrQuality.Standard,
                    eligibleSeasonNumbers = options.seasons.filter { it.eligible }.map { it.number },
                    blockedBy = blocked,
                    requiresApproval = options.requiresApproval,
                ),
            fourK = SeerrRequestOption(SeerrQuality.FourK, emptyList(), SeerrError.PermissionDenied, requiresApproval = true),
            reconciliationRequired = false,
            cast =
                entry.links("people").map { link ->
                    val member = catalog.entries.getValue(link.id).card
                    SeerrCastMember(
                        id = member.id.removePrefix("person-").toInt(),
                        creditId = null,
                        name = member.title,
                        character = link.subtitle,
                        profileUrl = visit.artwork(member.artwork?.id)?.imageUrl,
                    )
                },
        )
    }

    override suspend fun person(
        token: SeerrPublicationToken,
        personId: Int,
    ) = read(token) {
        val person = catalog.entries["person-$personId"] ?: return@read null
        val credits = person.links("seerr").map { media(it.id) }
        SeerrPerson(
            personId,
            person.card.title,
            person.overview,
            visit.artwork(person.card.artwork?.id)?.imageUrl,
            movies = credits.filter { it.key.type == SeerrMediaType.Movie },
            series = credits.filter { it.key.type == SeerrMediaType.Tv },
        )
    }

    override suspend fun similar(
        token: SeerrPublicationToken,
        key: SeerrMediaKey,
    ) = read(token) {
        val similar = entry(key)?.links("similar") ?: return@read null
        SeerrCatalogPage(similar.map { media(it.id) }, 1, 1)
    }

    override suspend fun resolveLibraryItem(
        token: SeerrPublicationToken,
        key: SeerrMediaKey,
        quality: SeerrQuality,
    ) = read(token, SeerrError.LibraryItemUnavailable) {
        val id = entry(key)?.libraryId ?: return@read null
        if (quality != SeerrQuality.Standard) return@read null
        SeerrLibraryItem(id, if (key.type == SeerrMediaType.Movie) MediaKind.Movie else MediaKind.Series, key)
    }

    override suspend fun quota(token: SeerrPublicationToken) = read(token) { quotas }

    override suspend fun request(
        token: SeerrPublicationToken,
        intent: SeerrRequestIntent,
    ) = read(token, SeerrError.InvalidSelection) {
        val entry = entry(intent.key) ?: return@read null
        if (intent.quality != SeerrQuality.Standard) return@read null
        val review = visit.reviewRequest(entry.card.id, intent.seasons) ?: return@read null
        visit.confirm(review)?.let { SeerrRequestCreated(it.row.summary()) }
    }

    override suspend fun isCurrent(
        token: SeerrPublicationToken,
        catalog: Boolean,
    ) = token == lease && visit.isOpen.value

    override suspend fun publishIfCurrent(
        token: SeerrPublicationToken,
        catalog: Boolean,
        publish: () -> Unit,
    ): Boolean = token == lease && visit.whileOpen { publish() } != null

    override suspend fun validateService(
        owner: SeerrOwner,
        url: String,
    ) = unsupported()

    override suspend fun connect(
        token: SeerrPublicationToken,
        method: SeerrLoginMethod,
        identifier: String,
        password: String,
    ) = unsupported()

    override suspend fun beginQuickConnect(token: SeerrPublicationToken) = unsupported()

    override suspend fun completeQuickConnect(token: SeerrPublicationToken) = unsupported()

    override suspend fun cancelAuthentication(token: SeerrPublicationToken) = read(token) { connection }

    override suspend fun disconnect(owner: SeerrOwner) = unsupported()

    override suspend fun reconcileRequest(token: SeerrPublicationToken) = unsupported()

    private fun unsupported() = SeerrResult.Failure(SeerrError.UnsupportedService)

    private fun pages(count: Int) = if (count == 0) 0 else (count - 1) / catalog.pageSize + 1

    private fun entry(key: SeerrMediaKey) = catalog.entries[requestId(key.tmdbId.toString())]?.takeIf { it.card.requestKey() == key }

    private fun media(id: String): SeerrMediaCard {
        val entry = catalog.entries.getValue(id)
        val status = visit.requestOptions(entry)?.status
        return SeerrMediaCard(
            key = entry.card.requestKey(),
            title = entry.card.title,
            year = entry.year,
            overview = entry.overview,
            posterUrl = visit.artwork(entry.card.artwork?.id)?.imageUrl,
            backdropUrl = visit.artwork(entry.backdrop?.id)?.imageUrl,
            standardAvailability = if (entry.availability == SeerrAvailability.Unknown) availability(status) else entry.availability,
            fourKAvailability = SeerrAvailability.Unknown,
        )
    }
}

private fun String.toQuota() = SeerrQuota(if (this == "Unlimited") SeerrQuotaKind.Unlimited else SeerrQuotaKind.Unavailable)

private fun DemoCard.requestKey() =
    SeerrMediaKey(if (kind == DemoKind.Movie) SeerrMediaType.Movie else SeerrMediaType.Tv, id.removePrefix("requests:").toInt())

private fun DemoHistoryRow.summary() =
    SeerrRequestSummary(
        requestId,
        card.requestKey(),
        SeerrQuality.valueOf(quality),
        SeerrRequestStatus.valueOf(status),
        seasons.map {
            it.number
        },
    )

private fun availability(status: String?): SeerrAvailability =
    when (status) {
        "Partially requested", SeerrRequestStatus.Pending.name -> SeerrAvailability.Pending
        SeerrRequestStatus.Approved.name -> SeerrAvailability.Processing
        else -> SeerrAvailability.entries.firstOrNull { it.name == status } ?: SeerrAvailability.Unknown
    }
