// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import kotlinx.coroutines.flow.StateFlow
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

fun interface ObserveTvFocusedCardZoomUseCase {
    operator fun invoke(): StateFlow<Boolean>
}

internal fun interface ObserveTvLibraryGridHeroUseCase {
    operator fun invoke(): StateFlow<Boolean>
}

internal fun interface SetTvFocusedCardZoomAction {
    suspend operator fun invoke(enabled: Boolean)
}

internal fun interface SetTvLibraryGridHeroAction {
    suspend operator fun invoke(enabled: Boolean)
}

val tvUiPreferencesModule =
    module {
        single<TvUiPreferencesStore> {
            SharedPreferencesTvUiPreferencesStore(androidContext())
        }
        single<ObserveTvFocusedCardZoomUseCase> { ObserveTvFocusedCardZoomUseCase { get<TvUiPreferencesStore>().focusedCardZoomEnabled } }
        single<ObserveTvLibraryGridHeroUseCase> { ObserveTvLibraryGridHeroUseCase { get<TvUiPreferencesStore>().showLibraryGridHero } }
        single<SetTvFocusedCardZoomAction> {
            SetTvFocusedCardZoomAction { enabled ->
                get<TvUiPreferencesStore>().setFocusedCardZoomEnabled(enabled)
            }
        }
        single<SetTvLibraryGridHeroAction> {
            SetTvLibraryGridHeroAction { enabled ->
                get<TvUiPreferencesStore>().setShowLibraryGridHero(enabled)
            }
        }
        viewModel { TvSettingsPreferencesViewModel(get(), get(), get(), get()) }
    }
