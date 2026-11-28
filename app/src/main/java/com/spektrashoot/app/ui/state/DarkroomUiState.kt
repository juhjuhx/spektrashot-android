package com.spektrashoot.app.ui.state

import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStock
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PhotoResult
import com.spektrashoot.app.render.RenderCoordinator

data class DarkroomUiState(
    val currentStock: FilmStock = FilmStockCatalogue.all.first(),
    val availableStocks: List<FilmStock> = FilmStockCatalogue.all,
    val currentTab: Int = 0, // 0: Film, 1: Print, 2: Tone, 3: Detail
    val activeEngine: EngineType = EngineType.SPECTRAL,
    val lastRenderEngine: EngineType = EngineType.SPECTRAL,
    val lastRenderRoute: RenderCoordinator.RenderRoute = RenderCoordinator.RenderRoute.FULL_FILM_RENDER,
    val lastRenderElapsedMs: Long = 0L,
    val isProcessing: Boolean = false,
    val showOriginal: Boolean = false,
    val isControlsExpanded: Boolean = true,
    val recipe: FilmRecipe = FilmRecipe(),
    val photoResult: PhotoResult? = null,
    val errorMessage: String? = null,
    val errorDiagnostic: DiagnosticInfo? = null,
    val showDiagnosticsSheet: Boolean = false,
    val showRecipeDialog: Boolean = false,
    val showSaveNameDialog: Boolean = false
)
