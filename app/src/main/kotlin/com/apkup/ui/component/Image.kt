package com.apkup.ui.component

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import com.apkup.R
import com.apkup.util.AppIconModel
import com.apkup.util.appIconCacheKey

internal val APP_ICON_REQUEST_SIZE: Size = Size(192, 192)

internal fun buildAppIconImageRequest(
    context: Context,
    packageName: String
): ImageRequest = ImageRequest.Builder(context)
    .data(AppIconModel(packageName))
    .size(APP_ICON_REQUEST_SIZE)
    .memoryCacheKey(appIconCacheKey(packageName))
    .build()

@Composable
private fun BaseLoadingImage(
    request: ImageRequest,
    modifier: Modifier,
    color: Color = Color.Transparent,
    contentDescription: String? = null
) = AsyncImage(
    model = request,
    contentDescription = contentDescription,
    modifier = modifier
        .padding(10.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(color),
    contentScale = ContentScale.Fit,
    error = painterResource(R.drawable.ic_empty),
    placeholder = painterResource(R.drawable.ic_empty)
)

@Composable
fun LoadingImageApp(
    packageName: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Transparent,
    contentDescription: String? = null
) {
    val context = LocalContext.current
    val request = remember(context, packageName) {
        buildAppIconImageRequest(context, packageName)
    }
    BaseLoadingImage(request, modifier, color, contentDescription)
}
