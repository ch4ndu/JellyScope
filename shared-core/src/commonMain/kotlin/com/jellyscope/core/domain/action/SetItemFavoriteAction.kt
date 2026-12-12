// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.action

import com.jellyscope.core.data.repository.MediaRepository
import com.jellyscope.core.domain.model.AccountIdentity

class SetItemFavoriteAction(
    private val mediaRepository: MediaRepository,
) {
    suspend operator fun invoke(
        expectedAccountIdentity: AccountIdentity,
        itemId: String,
        favorite: Boolean,
    ) = mediaRepository.setFavorite(expectedAccountIdentity, itemId = itemId, favorite = favorite)
}
