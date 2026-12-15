package dev.aurral.android

import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

private val swatches get() = listOf(
    "Aurral" to Color(0xFFC4BCF2), tr("Verde", "Green") to Color(0xFF37D77C), tr("Azul", "Blue") to Color(0xFF439AFF),
    "Coral" to Color(0xFFFF7659), tr("Rosa", "Pink") to Color(0xFFFD65AA), tr("Dourado", "Gold") to Color(0xFFFFC84D),
    tr("Turquesa", "Turquoise") to Color(0xFF3ED7DD), tr("Grafite", "Graphite") to Color(0xFF989DAA)
)

internal class Tints(private val prefs: SharedPreferences) {
    var oled by mutableStateOf(prefs.getBoolean("oled",false))
    var sync by mutableStateOf(prefs.getBoolean("syncColor",false))
    var accent by mutableIntStateOf(prefs.getInt("accent",0))
    var base by mutableIntStateOf(prefs.getInt("base",0))
    fun save() {
        prefs.edit().putBoolean("oled",oled).putBoolean("syncColor",sync)
            .putInt("accent",accent).putInt("base",base).apply()
    }
}

internal val LocalTints = staticCompositionLocalOf<Tints> { error(tr("Personalização indisponível", "Appearance unavailable")) }
internal val ColorScheme.isDark get() = surface.luminance() < .4f

@Composable
internal fun ThemedApp(tints: Tints, art: String, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.isDark
    val pair = if (tints.sync && art.isNotBlank()) coverColors(art) else null
    val source = pair?.first ?: swatches[tints.accent].second
    val bg = pair?.second ?: swatches[tints.base].second
    val accent = if (pair == null && tints.accent==0) scheme.primary
        else if (dark) lerp(source,Color.White,.25f) else lerp(source,Color.Black,.53f)
    val backgroundTarget = when {
        dark && tints.oled -> Color.Black
        tints.base==0 && pair==null -> scheme.surface
        dark -> lerp(bg,Color.Black,.82f)
        else -> lerp(bg,Color.White,.87f)
    }
    val surface by androidx.compose.animation.animateColorAsState(backgroundTarget,label=tr("Fundo", "Background"))
    val custom = scheme.copy(primary=accent,secondary=accent,background=surface,surface=surface,
        onPrimary=if(accent.luminance()>.36f) Color.Black else Color.White,
        surfaceVariant=lerp(surface,accent,.12f),surfaceContainer=lerp(surface,accent,.06f),
        surfaceContainerHigh=lerp(surface,accent,.11f),surfaceContainerHighest=lerp(surface,accent,.16f),
        secondaryContainer=lerp(surface,accent,.22f),onSecondaryContainer=scheme.onSurface)
    CompositionLocalProvider(LocalTints provides tints) {
        MaterialTheme(colorScheme=custom, typography=appType) {
            Surface(Modifier.fillMaxSize(),content=content)
        }
    }
}

@Composable
internal fun ColorOptions(settings:Tints) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(tr("Sincronizar cores com a capa", "Match cover colors"),Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
        Switch(settings.sync,{settings.sync=it; settings.save()})
    }
    if (settings.sync) Text(tr("O destaque e o fundo acompanham a música. O OLED mantém o fundo preto.", "Accent and background follow the music. OLED keeps a black background."),style=MaterialTheme.typography.bodySmall)
    listOf(tr("Fundo do aplicativo", "App background"),tr("Destaque e ícones", "Accent and icons")).forEachIndexed { row,label ->
        Text(label,style=MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            swatches.forEachIndexed { i,(name,color) ->
                val active = (if(row==0) settings.base else settings.accent)==i
                Box(Modifier.size(46.dp).clickable {
                    settings.sync=false
                    if(row==0) settings.base=i else settings.accent=i
                    settings.save()
                }.semantics { contentDescription=label+" · "+name; selected=active && !settings.sync }
                    .padding(5.dp).background(color,CircleShape),contentAlignment=Alignment.Center) {
                    if(active && !settings.sync) Icon(Icons.Default.Check,null,tint=Color.Black)
                }
            }
        }
    }
}
