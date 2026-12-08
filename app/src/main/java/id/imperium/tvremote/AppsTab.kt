package id.imperium.tvremote

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AppsTab(vm: RemoteViewModel) {
    LaunchedEffect(vm.connected) { if (vm.connected && vm.apps.isEmpty()) vm.loadApps() }
    val favorites = vm.apps.filter { it.component in vm.favorites }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(2) }) { SectionTitle(stringResource(R.string.favorites)) }
        if (favorites.isEmpty()) {
            item(span = { GridItemSpan(2) }) {
                Text(stringResource(R.string.favorites_hint), color = TextDim, fontSize = 13.sp)
            }
        }
        items(favorites, key = { "fav-" + it.component }) { app ->
            Row(
                Modifier
                    .height(84.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(SurfaceHigh)
                    .border(1.dp, Accent.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
                    .clickable { vm.launch(app) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(app, 44)
                Spacer(Modifier.width(10.dp))
                Text(app.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        item(span = { GridItemSpan(2) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(R.string.all_apps), Modifier.weight(1f))
                IconButton(onClick = { vm.loadApps() }, enabled = vm.connected) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.reload), tint = TextDim)
                }
            }
        }
        if (vm.apps.isEmpty()) {
            item(span = { GridItemSpan(2) }) {
                Text(if (vm.connected) stringResource(R.string.loading) else stringResource(R.string.connect_first), color = TextDim, fontSize = 13.sp)
            }
        }
        items(vm.apps, key = { it.component }, span = { GridItemSpan(2) }) { app ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Surface)
                    .clickable { vm.launch(app) }
                    .padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(app, 40)
                Spacer(Modifier.width(12.dp))
                Text(app.label, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val fav = app.component in vm.favorites
                IconButton(onClick = { vm.toggleFavorite(app) }) {
                    Icon(
                        if (fav) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = if (fav) stringResource(R.string.remove_favorite) else stringResource(R.string.add_favorite),
                        tint = if (fav) Accent else TextDim,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = modifier.padding(top = 4.dp))
}

@Composable
private fun AppIcon(app: TvApp, sizeDp: Int) {
    val icon = app.icon
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = Modifier.size(sizeDp.dp).clip(RoundedCornerShape(10.dp)))
    } else {
        Box(Modifier.size(sizeDp.dp).clip(RoundedCornerShape(10.dp)).background(SurfaceHigh), contentAlignment = Alignment.Center) {
            Text(app.label.take(1), color = Color.White, fontSize = (sizeDp / 2).sp)
        }
    }
}
