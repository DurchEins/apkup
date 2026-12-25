package com.apkup.ui.component

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

internal fun nextAutoResizeFontSizeSp(
	currentFontSizeSp: Float,
	minFontSizeSp: Float,
	stepSp: Float = 1f
): Float {
	if (currentFontSizeSp <= minFontSizeSp) return minFontSizeSp
	return (currentFontSizeSp - stepSp).coerceAtLeast(minFontSizeSp)
}

@Composable
fun AutoResizeText(
	text: String,
	modifier: Modifier = Modifier,
	style: TextStyle = LocalTextStyle.current,
	color: Color = style.color,
	maxLines: Int = 1,
	minFontSize: TextUnit = 8.sp,
	fontWeight: FontWeight? = null,
	softWrap: Boolean = (maxLines > 1),
	overflow: TextOverflow = TextOverflow.Clip,
	textAlign: TextAlign? = null
) {
	var scaledTextStyle by remember(text, style, maxLines, minFontSize) { mutableStateOf(style) }
	var readyToDraw by remember(text, style, maxLines, minFontSize) { mutableStateOf(false) }

	Text(
		text = text,
		modifier = modifier.drawWithContent {
			if (readyToDraw) drawContent()
		},
		style = scaledTextStyle,
		color = color,
		maxLines = maxLines,
		fontWeight = fontWeight,
		softWrap = softWrap,
		overflow = overflow,
		textAlign = textAlign,
		onTextLayout = { textLayoutResult ->
			val isEllipsized = textLayoutResult.lineCount > 0 &&
				textLayoutResult.isLineEllipsized(textLayoutResult.lineCount - 1)
			if (textLayoutResult.hasVisualOverflow || isEllipsized) {
				val currentFontSize = scaledTextStyle.fontSize
				if (currentFontSize.isSp && currentFontSize > minFontSize) {
					scaledTextStyle = scaledTextStyle.copy(
						fontSize = nextAutoResizeFontSizeSp(
							currentFontSizeSp = currentFontSize.value,
							minFontSizeSp = minFontSize.value
						).sp
					)
				} else {
					readyToDraw = true
				}
			} else {
				readyToDraw = true
			}
		}
	)
}

