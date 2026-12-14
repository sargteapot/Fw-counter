package nz.co.fordwalls.fwcounter

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/**
 * Thin-film-inspired surface. All brushes and reflection paths are cached at
 * the measured size. No bitmap, shader dependency, blur or continuous animation.
 */
internal fun Modifier.soapFilm(tint:Color,opacity:Float,round:Boolean,editing:Boolean)=drawWithCache {
    val w=size.width
    val h=size.height
    val short=minOf(w,h)
    val radius=if(round)short/2f else (short*.32f).coerceIn(16.dp.toPx().coerceAtMost(short/2f),36.dp.toPx()).coerceAtMost(short/2f)
    val a=opacity.coerceIn(.2f,1f)
    fun film(c:Color,alpha:Float)=c.copy(alpha=alpha*a)
    val hue=lerp(tint,Color.White,.25f)
    val cyan=lerp(hue,Color(0xFF8BE5F1),.62f)
    val pink=lerp(hue,Color(0xFFF7B4DC),.57f)
    val lilac=lerp(hue,Color(0xFFB6A8FF),.60f)
    val gold=lerp(hue,Color(0xFFF9E2AC),.51f)
    val cr=CornerRadius(radius,radius)
    val outline=Path().apply{
        addRoundRect(androidx.compose.ui.geometry.RoundRect(0f,0f,w,h,cr,cr,cr,cr))
    }
    // Nearly clear center; the user's tint remains visible through the film.
    val wash=Brush.radialGradient(
        0f to film(tint,.11f),.48f to film(tint,.16f),.8f to film(hue,.25f),1f to film(tint,.42f),
        center=Offset(w*.48f,h*.48f),radius=maxOf(w,h)*.72f)
    val upper=Brush.radialGradient(
        0f to film(cyan,.34f),.42f to film(hue,.13f),1f to Color.Transparent,
        center=Offset(w*.23f,h*.07f),radius=maxOf(w,h)*.68f)
    val lower=Brush.radialGradient(
        0f to film(pink,.32f),.40f to film(lilac,.17f),1f to Color.Transparent,
        center=Offset(w*.79f,h*.98f),radius=maxOf(w,h)*.60f)
    val interference=Brush.sweepGradient(
        0f to film(cyan,.78f),.14f to film(lilac,.72f),.27f to film(pink,.85f),
        .40f to film(gold,.65f),.53f to film(hue,.38f),.69f to film(cyan,.96f),
        .81f to film(Color.White,.86f),.91f to film(pink,.60f),1f to film(cyan,.78f),
        center=Offset(w/2f,h/2f))
    val inner=Brush.sweepGradient(
        0f to film(hue,.12f),.22f to film(pink,.46f),.45f to film(gold,.16f),
        .66f to film(cyan,.45f),.84f to film(Color.White,.28f),1f to film(hue,.12f),
        center=Offset(w/2f,h/2f))
    val specular=Brush.linearGradient(
        0f to Color.Transparent,.20f to film(Color.White,.92f),.52f to film(cyan,.7f),1f to Color.Transparent,
        start=Offset(w*.08f,h*.42f),end=Offset(w*.79f,h*.03f))
    val reflection=Path().apply{
        if(round && w<=h*1.15f && h<=w*1.15f){
            moveTo(w*.10f,h*.43f)
            cubicTo(w*.12f,h*.18f,w*.37f,h*.08f,w*.58f,h*.095f)
        }else{
            moveTo(w*.07f,h*.40f)
            cubicTo(w*.075f,h*.13f,w*.20f,h*.07f,w*.45f,h*.07f)
        }
    }
    val reflected=Path().apply{
        moveTo(w*.93f,h*.64f)
        cubicTo(w*.89f,h*.83f,w*.73f,h*.91f,w*.55f,h*.94f)
    }
    val bounce=Brush.linearGradient(
        0f to Color.Transparent,.45f to film(pink,.62f),.75f to film(cyan,.40f),1f to Color.Transparent,
        start=Offset(w*.95f,h*.57f),end=Offset(w*.53f,h*.97f))
    val rim=1.2.dp.toPx().coerceAtMost(short*.05f)
    fun insetSize(inset:Float)=Size((w-2*inset).coerceAtLeast(0f),(h-2*inset).coerceAtLeast(0f))
    onDrawBehind {
        if(w<=0f || h<=0f)return@onDrawBehind
        clipPath(outline){
            drawRoundRect(wash,cornerRadius=cr)
            drawRoundRect(upper,cornerRadius=cr)
            drawRoundRect(lower,cornerRadius=cr)
            // Broad soft optical rim beneath the very thin interference edge.
            val soft=rim*2.2f
            drawRoundRect(inner,topLeft=Offset(soft,soft),size=insetSize(soft),
                cornerRadius=CornerRadius((radius-soft).coerceAtLeast(0f)),style=Stroke(rim*3.3f))
            val edge=rim*.8f
            drawRoundRect(interference,topLeft=Offset(edge,edge),size=insetSize(edge),
                cornerRadius=CornerRadius((radius-edge).coerceAtLeast(0f)),style=Stroke(rim))
            drawPath(reflection,specular,style=Stroke(rim*1.2f,cap=StrokeCap.Round))
            drawPath(reflected,bounce,style=Stroke(rim*.8f,cap=StrokeCap.Round))
            if(editing)drawRoundRect(Color.White.copy(alpha=.8f),topLeft=Offset(rim*2,rim*2),size=insetSize(rim*2),
                cornerRadius=CornerRadius((radius-rim*2).coerceAtLeast(0f)),style=Stroke(.8.dp.toPx()))
        }
    }
}
