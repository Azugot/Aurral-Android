package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class PlayerStyle(private val title: String) {
    SIMPLE("Simple"), HALF_LIGHT("Half Light"), HALF_DARK("Half Dark"),
    FULL_LIGHT("Full Light"), FULL_DARK("Full Dark"), SOLID("Full Dark Only"),
    MIX("Full Mix"), DARKER("Full Mix Darker"), BLUR("Blurred cover"), BLACK("Full Mix Black");

    val label get() = if (this == BLUR) tr("Capa desfocada",title) else title

    fun brush(colors: Pair<Color,Color>, light: Boolean): Brush {
        val base = if (light) Color(0xFFF6F3EA) else Color(0xFF141318)
        val (a,b) = colors
        val stops = when (this) {
            SIMPLE -> listOf(base,base)
            HALF_LIGHT -> listOf(a,base,base)
            HALF_DARK -> listOf(b,base,base)
            FULL_LIGHT -> listOf(a,base)
            FULL_DARK -> listOf(b,base)
            SOLID -> listOf(b,b)
            MIX, BLUR -> listOf(a,b)
            DARKER -> listOf(a,b,lerp(b,base,.52f))
            BLACK -> listOf(a,b,if (light) Color.White else Color.Black)
        }
        return Brush.verticalGradient(stops.mapIndexed { i,color ->
            if (color == base || color == Color.Black || color == Color.White) color
            else if (light) lerp(color,base,if (i == 0) .38f else .73f)
            else lerp(color,Color.Black,if (i == 0 && this != SOLID) .27f else .64f)
        })
    }
}

internal val LocalStyle = compositionLocalOf { PlayerStyle.BLACK }
private val sample = Color(0xFF9ADB52) to Color(0xFF00AA99)

@Composable
internal fun PlayerBackdrop(path: String) {
    val style = LocalStyle.current
    if (style == PlayerStyle.SIMPLE && LocalTints.current.oled && MaterialTheme.colorScheme.isDark) {
        Spacer(Modifier.fillMaxSize().background(Color.Black))
        return
    }
    val colors = if (style == PlayerStyle.SIMPLE) sample else coverColors(path)
    Spacer(Modifier.fillMaxSize().background(style.brush(colors,!MaterialTheme.colorScheme.isDark)))
    if (style == PlayerStyle.BLUR) BlurredCover(path)
}

@Composable
internal fun Appearance(changeTheme: () -> Unit, select: (PlayerStyle) -> Unit, close: () -> Unit) {
    val light = !MaterialTheme.colorScheme.isDark
    val selected = LocalStyle.current
    val tints = LocalTints.current
    Dialog(close,DialogProperties(usePlatformDefaultWidth = false,decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack,tr("Voltar", "Back")) }
                    Text(tr("Personalização", "Appearance"),style = MaterialTheme.typography.titleLarge,fontWeight = FontWeight.Bold)
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Miniplayer",style=MaterialTheme.typography.titleMedium)
                    streamSwitch("miniPrevious",label=tr("Mostrar anterior","Show previous"))
                    streamSwitch("miniNext",label=tr("Mostrar próxima","Show next"))
                    Text(tr("Tema do aplicativo", "App theme"),style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(tr("Claro", "Light"),tr("Escuro", "Dark"),"OLED").forEachIndexed { i,name ->
                            val checked = when { light -> i==0; tints.oled -> i==2; else -> i==1 }
                            FilterChip(checked,{
                                if (light != (i == 0)) changeTheme()
                                tints.oled = i==2
                                tints.save()
                            },{ Text(name,fontSize=13.sp,maxLines=1) },
                                Modifier.heightIn(min=46.dp),leadingIcon = {
                                    if (checked) Icon(Icons.Default.Check,null)
                                    else Box(Modifier.size(16.dp).background(if (i==0) Color.White else Color.Black, RoundedCornerShape(5.dp)))
                                })
                        }
                    }
                    ColorOptions(tints)
                    Text(tr("Fundo da tela de reprodução", "Player background"),style = MaterialTheme.typography.titleMedium)
                    PlayerStyle.entries.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { style ->
                                val active = selected == style
                                val shape = RoundedCornerShape(16.dp)
                                Column(Modifier.weight(1f).clip(shape).background(style.brush(sample,light))
                                    .border(if (active) 2.dp else 1.dp,if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,shape)
                                    .clickable { select(style) }.semantics { this.selected = active }
                                    .padding(vertical = 14.dp,horizontal = 4.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.widthIn(max=104.dp).fillMaxWidth(.72f).aspectRatio(1f)
                                        .background(Brush.linearGradient(listOf(Color(0xFF302F36),Color(0xFF09090C))),RoundedCornerShape(10.dp)),
                                        contentAlignment = Alignment.Center) {
                                        if (active) Icon(Icons.Default.Check,null,tint = Color.White,modifier = Modifier.size(32.dp))
                                    }
                                    Box(Modifier.heightIn(min=46.dp),contentAlignment = Alignment.Center) {
                                        Text(style.label,textAlign = TextAlign.Center,fontSize = 13.sp,lineHeight = 15.sp,fontWeight = FontWeight.Bold)
                                    }
                                    Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceEvenly) {
                                        Icon(painterResource(R.drawable.ic_previous),null,Modifier.size(17.dp))
                                        if (active) Icon(painterResource(R.drawable.ic_pause),null,Modifier.size(17.dp))
                                        else Icon(Icons.Default.PlayArrow,null,Modifier.size(17.dp))
                                        Icon(painterResource(R.drawable.ic_next),null,Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                    }
                    Text(tr("As cores acompanham a capa da música nos dois players.", "Both players use colors from the cover art."),style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}
