// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.action

import com.jellyscope.core.data.repository.MediaRepository
import com.jellyscope.core.domain.model.AccountIdentity

class SetItemPlayedAction(
    private val mediaRepository: MediaRepository,
) {
    suspend operator fun invoke(
        expectedAccountIdentity: AccountIdentity,
        itemId: String,
        played: Boolean,
    ) = mediaRepository.setPlayed(expectedAccountIdentity, itemId = itemId, played = played)
}
