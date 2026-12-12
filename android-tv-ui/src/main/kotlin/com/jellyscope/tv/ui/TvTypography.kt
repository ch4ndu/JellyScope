// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.jellyscope.ui.component.DetailBodyStyle as TvBodyStyle
import com.jellyscope.ui.component.DetailHeadlineStyle as TvHeadlineStyle
import com.jellyscope.ui.component.DetailSecondaryStyle as TvSecondaryStyle
import com.jellyscope.ui.component.DetailTitleStyle as TvTitleStyle

internal val TvScreenHeaderStyle
    @Composable get() = TvHeadlineStyle.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold)

internal val TvPickerTitleStyle
    @Composable get() = TvTitleStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold)

internal val TvHeroTitleStyle
    @Composable get() = TvHeadlineStyle.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold)

internal val TvHeroMetadataStyle
    @Composable get() = TvBodyStyle.copy(fontSize = 14.sp)

internal val TvHeroOverviewStyle
    @Composable get() = TvSecondaryStyle.copy(fontSize = 13.sp)

internal val TvHomeRowTitleStyle
    @Composable get() = TvTitleStyle.copy(fontSize = 17.sp)

internal val TvCardLabelStyle
    @Composable get() = TvBodyStyle.copy(fontSize = 12.sp)

internal val TvDiscoverFacetTitleStyle
    @Composable get() = TvBodyStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

internal val TvPlayerSmallTitleStyle
    @Composable get() = TvTitleStyle.copy(fontSize = 14.sp)

internal val TvPlayerQueueTitleStyle
    @Composable get() = TvTitleStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold)

internal val TvPlayerNowPlayingTitleStyle
    @Composable get() = TvTitleStyle.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold)

internal val TvPlayerNowPlayingMetadataStyle
    @Composable get() = TvSecondaryStyle.copy(fontSize = 13.sp)

internal val TvPlayerSectionTitleStyle
    @Composable get() = TvTitleStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold)
