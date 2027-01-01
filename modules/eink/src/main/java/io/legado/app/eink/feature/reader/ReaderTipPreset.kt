package io.legado.app.eink.feature.reader

import io.legado.app.eink.contract.ReaderTextStyle

internal enum class ReaderTipPreset {
    SIMPLE, PROGRESS, DETAIL;

    fun applyTo(style: ReaderTextStyle): ReaderTextStyle = style.copy(
        headerMode = if (this == DETAIL) 1 else 2,
        footerVisible = true,
        headerLeftContent = if (this == DETAIL) 7 else 0,
        headerMiddleContent = 0,
        headerRightContent = if (this == DETAIL) 9 else 0,
        footerLeftContent = if (this == SIMPLE) 0 else 1,
        footerMiddleContent = if (this == SIMPLE) 6 else 0,
        footerRightContent = when (this) {
            SIMPLE -> 0
            PROGRESS -> 5
            DETAIL -> 6
        },
        headerDivider = this == DETAIL,
        footerDivider = this == DETAIL,
    )
}
