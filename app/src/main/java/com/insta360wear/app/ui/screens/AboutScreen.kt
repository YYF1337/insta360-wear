package com.insta360wear.app.ui.screens

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360wear.app.R
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.ui.components.KKeyValueRow
import com.insta360wear.app.ui.components.KNavRow
import com.insta360wear.app.ui.components.KSectionTitle
import com.insta360wear.app.ui.components.KDim
import com.insta360wear.app.ui.components.KPanel
import com.insta360wear.app.ui.components.KText
import com.insta360wear.app.ui.components.PageShell

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val pkgInfo = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
    }
    val versionName = pkgInfo?.versionName ?: "—"
    @Suppress("DEPRECATION")
    val versionCode = pkgInfo?.versionCode?.toString() ?: "—"
    val appLabel = remember {
        runCatching { ctx.packageManager.getApplicationLabel(ctx.applicationInfo).toString() }.getOrDefault("Insta360 Wear")
    }

    PageShell("About", onBack) {
        Column(
            Modifier.fillMaxWidth().padding(top = 4.dp).background(KPanel, RoundedCornerShape(16.dp)).padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher),
                contentDescription = "App icon",
                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)),
                contentScale = ContentScale.Fit,
            )
            Spacer(Modifier.height(12.dp))
            Text(tr(appLabel), color = KText, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(tr("Version $versionName ($versionCode)"), color = KDim, fontSize = 13.sp, textAlign = TextAlign.Center)
        }

        KSectionTitle("Application")
        KKeyValueRow("Version:", "$versionName ($versionCode)")
        KKeyValueRow("Package:", ctx.packageName)
        KKeyValueRow("ABI:", Build.SUPPORTED_ABIS.firstOrNull() ?: "armeabi-v7a")
        KKeyValueRow("System:", "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        KKeyValueRow("License:", "MITNC-1.0")

        KSectionTitle("Author")
        Row(
            Modifier.fillMaxWidth().padding(vertical = 5.dp).background(KPanel, RoundedCornerShape(12.dp))
                .clickable { runCatching { uriHandler.openUri("https://github.com/YYF1337") } }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.avatar_author),
                contentDescription = "Author avatar",
                modifier = Modifier.size(44.dp).clip(CircleShape),
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("L3YF (@YYF1337)"), color = KText, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tr("Author · github.com/YYF1337"), color = KDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = KDim)
        }

        KSectionTitle("Project")
        KNavRow(label = "Project Repository", subtitle = "github.com/YYF1337/insta360-wear") {
            runCatching { uriHandler.openUri("https://github.com/YYF1337/insta360-wear") }
        }
        KNavRow(label = "License", subtitle = "MIT + NO CLAUDE License (MITNC-1.0)") {
            runCatching { uriHandler.openUri("https://github.com/YYF1337/insta360-wear/blob/main/LICENSE") }
        }
    }
}
