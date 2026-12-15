package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.ai.assistance.operit.data.model.CatBreed
import com.ai.assistance.operit.data.model.PetCare
import kotlin.math.*

// 同一只猫的耳朵、背毛和面颊来自领养原画。只截取没有五官的区域，眼神和表情才能单独活动。
private class CatCoat(val ear:IntRect,val back:IntRect,val cheek:IntRect)
private val cloudCoat=CatCoat(IntRect(467,222,611,373),IntRect(101,367,255,488),IntRect(360,486,558,563))
private val sunCoat=CatCoat(IntRect(886,21,1080,194),IntRect(722,529,836,640),IntRect(861,498,917,540))
private val rainCoat=CatCoat(IntRect(1552,219,1724,370),IntRect(1688,420,1877,575),IntRect(1670,447,1855,559))

@Composable
internal fun RoomKitten(
    atlas: ImageBitmap,
    breed: CatBreed,
    room: PetCare,
    phase: () -> Float,
    progress: () -> Float,
    modifier: Modifier
) {
    Canvas(modifier) {
        val factor = min(size.width / 166f, size.height / 137f)
        withTransform({
            translate(size.width * .5f, size.height)
            scale(factor, factor, Offset.Zero)
            translate(-83f, -137f)
        }) { kitten(atlas, breed, room, phase(), progress()) }
    }
}

private fun DrawScope.kitten(atlas: ImageBitmap, breed: CatBreed, room: PetCare, t: Float, progress: Float) {
    val sun=breed==CatBreed.SUN
    val rain=breed==CatBreed.RAIN
    val coat=when(breed){CatBreed.CLOUD->cloudCoat;CatBreed.SUN->sunCoat;CatBreed.RAIN->rainCoat}
    fun texture(source:IntRect,x:Int,y:Int,w:Int,h:Int,opacity:Float){
        drawImage(atlas,srcOffset=IntOffset(source.left,source.top),srcSize=IntSize(source.width,source.height),
            dstOffset=IntOffset(x,y),dstSize=IntSize(w,h),alpha=opacity)
    }
    val milk=Color(0xfffff2dc)
    val ink=Color(0xff412e36)
    val rose=Color(0xffeb8d7c)
    val honey=Color(0xffffb544)
    val fur=when(breed){CatBreed.CLOUD->Color(0xfffff5df);CatBreed.RAIN->Color(0xff7183a6);CatBreed.SUN->Color(0xffffaf55)}
    val shadow=when(breed){CatBreed.CLOUD->Color(0xffdca995);CatBreed.RAIN->Color(0xff414969);CatBreed.SUN->Color(0xffb95932)}
    val light=when(breed){CatBreed.CLOUD->Color(0xfffffdf3);CatBreed.RAIN->Color(0xffb7bcce);CatBreed.SUN->Color(0xffffd384)}
    val wave=sin((t*2*PI).toFloat())
    val active = progress > 0f && progress < 1f
    val ease = minOf(1f, progress * 6, (1f - progress) * 6)
    val eat = active && room == PetCare.FEED
    val bath = active && room == PetCare.BATH
    val sleepy = active && room == PetCare.REST
    val fast = sin(progress * 10 * PI.toFloat())
    fun oval(c:Color,x:Float,y:Float,w:Float,h:Float)=drawOval(c,Offset(x-w/2,y-h/2),Size(w,h))
    fun hair(c:Color,x:Float,y:Float,x2:Float,y2:Float,w:Float)=drawLine(c,Offset(x,y),Offset(x2,y2),w,StrokeCap.Round)
    fun arc(c:Color,x:Float,y:Float,w:Float,h:Float,start:Float,angle:Float,stroke:Float)=
        drawArc(c,start,angle,false,Offset(x-w/2,y-h/2),Size(w,h),style=Stroke(stroke,cap=StrokeCap.Round))
    fun dot(c:Color,x:Float,y:Float,r:Float)=drawCircle(c,r,Offset(x,y))
    withTransform({scale(1f,.16f,Offset(83f,121f))}){
        drawCircle(Brush.radialGradient(listOf(Color(0x8531263a),Color(0x4731263a),Color(0x0031263a)),
            center=Offset(83f,121f),radius=73f),73f,Offset(83f,121f))
    }
    // 吃饭时低头，入睡时收爪。浴缸的前沿由房间画面遮挡。
    withTransform({
        if (sleepy) scale(1f, 1f - ease * .19f, Offset(83f, 120f))
    }) {
        val torso = .84f
        val x = 83f
        val y = 55f + wave * 1.6f + ease * when (room) {
            PetCare.FEED -> 44f + fast * 6f
            PetCare.BATH -> fast * 4f
            PetCare.REST -> 25f
        }
        val tail=Path().apply {
            moveTo(55f,99f)
            if(sun){
                cubicTo(0f,122f,8f,23f,25f+wave*4,30f)
                cubicTo(43f+wave*5,32f,33f,48f,27f,47f)
            }else if(rain){
                cubicTo(8f,90f,4f,126f,57f,123f)
                quadraticBezierTo(86f,119f,102f+wave*7f,128f)
            }else{
                cubicTo(-10f,128f,19f,48f+wave*4,44f,76f)
                cubicTo(55f,85f,39f,97f,32f,89f)
            }
        }
        val tailWidth=(if(!sun && !rain)24f else 14f)*torso
        fun tailStroke(c:Color,w:Float)=drawPath(tail,c,style=Stroke(w,cap=StrokeCap.Round))
        tailStroke(shadow,tailWidth+2f)
        drawPath(tail,Brush.linearGradient(listOf(light,fur,shadow),Offset(9f,51f),Offset(67f,142f)),
            style=Stroke(tailWidth,cap=StrokeCap.Round))
        if(sun){
            hair(shadow,12f,67f,23f,67f,5f)
            hair(shadow,13f,52f,23f,53f,5f)
        }
        if(rain)hair(milk,88f,124f,102f+wave*7f,128f,tailWidth)
        withTransform({scale(torso,torso,Offset(90f,120f))}){
            oval(shadow,73f,93f,95f,56f)
            val back=Path().apply {addOval(Rect(24.5f,59.5f-wave,119.5f,118.5f+wave))}
            drawPath(back,Brush.radialGradient(listOf(light,fur,shadow),Offset(42f,72f),65f))
            clipPath(back){texture(coat.back,24,58,96,63,.85f)}
            oval(milk,x,93f,50f,47f)
            drawOval(Brush.radialGradient(listOf(fur,shadow),Offset(38f,91f),39f),
                Offset(28f,83.5f),Size(38f,35f),alpha=.44f)
            oval(milk,48f,114f,25f,14f)
        }
        hair(Color(0xffb86869),x-23,81f,x,86f,8f)
        hair(Color(0xff6e8869),x,86f,x+23,81f,8f)
        drawPath(starPath(x,91f,8.6f,4.7f),Color(0xffad6034))
        drawPath(starPath(x,90f,8.2f,4.5f),Brush.linearGradient(
            listOf(Color(0xfffff2a3),honey),Offset(x-4,85f),Offset(x+3,94f)))
        for(side in listOf(-1,1)){
            val lift = if (bath) (side * fast + 1) * 13f * ease else 0f
            val px = x + side * (14f + lift * .48f)
            val py=113f-lift
            hair(if(rain)fur else milk,x+side*16,94f,px,py,15f)
            oval(Color(0xffd9b097),px,py+1,23f,16f)
            drawOval(Brush.verticalGradient(listOf(milk,Color(0xffefccaf)),py,py+9f),
                Offset(px-11.5f,py-8f),Size(23f,16f))
            if(lift>12f){
                dot(milk,px,py-3,12f)
                dot(rose,px,py,5f)
                for(i in -1..1)dot(rose,px+5*i,py-6f+abs(i),1.9f)
            }else for(i in -1..0)hair(Color(0x669f735d),px+i*6+3,py+4,px+i*6+3,py+6,1f)
        }
        withTransform({
            translate(x, y)
            val tilt = when (room) {
                PetCare.FEED -> fast * 3f
                PetCare.BATH -> fast * 9f
                PetCare.REST -> -12f
            }
            rotate(ease * tilt, Offset.Zero)
        }) {
            for(side in listOf(-1,1))withTransform({
                scale(side.toFloat(),1f,Offset.Zero)
                rotate(wave * 3f, Offset(29f, -21f))
            }){
                texture(coat.ear,10,-51,33,44,1f)
            }
            val head=Path().apply {
                moveTo(0f,-34f);cubicTo(29f,-35f,44f,-18f,46f,1f)
                lineTo(49f,7f);lineTo(46f,6f);quadraticBezierTo(47f,12f,49f,14f)
                lineTo(44f,13f);cubicTo(33f,35f,-33f,35f,-44f,13f)
                lineTo(-49f,14f);quadraticBezierTo(-47f,12f,-46f,6f)
                lineTo(-49f,7f);lineTo(-46f,1f);cubicTo(-44f,-18f,-29f,-35f,0f,-34f)
            }
            drawPath(head,Brush.radialGradient(listOf(light,fur,fur,shadow),Offset(-17f,-26f),72f))
            clipPath(head){texture(coat.cheek,-49,-35,98,66,.46f)}
            drawPath(head,Brush.linearGradient(listOf(Color(0xffffe4b3),shadow),Offset(-22f,-26f),Offset(6f,28f)),
                alpha=.8f,style=Stroke(1.3f))
            if(rain){
                drawPath(Path().apply {
                    moveTo(0f,-33f);cubicTo(8f,-24f,10f,3f,43f,10f)
                    cubicTo(32f,37f,-32f,37f,-43f,10f)
                    cubicTo(-10f,3f,-8f,-24f,0f,-33f)
                },milk)
                drawPath(Path().apply {moveTo(0f,-26f);cubicTo(17f,-4f,-17f,-4f,0f,-26f)},shadow)
            }else if(sun){
                for(i in -1..1)hair(shadow,12f*i,-29f,9f*i,-16f-abs(i)*3f,5f)
                for(side in listOf(-1,1)){
                    hair(shadow,42f*side,-6f,35f*side,-4f,3f)
                    hair(shadow,43f*side,0f,37f*side,1f,2.6f)
                }
                oval(milk,0f,14f,44f,26f)
            }else drawPath(starPath(0f,-19f,9f,4.5f),honey)
            for(side in listOf(-1,1)) {
                val eye=side*19f
                val shut = sleepy || eat || (bath && fast > 0f) || t in .91f.. .94f
                if(shut)arc(ink,eye,if(sleepy)-2f else 5f,13f,10f,if(sleepy)15f else 195f,150f,2.7f)
                else {
                    val iris=if(rain)Color(0xff72c6c1) else Color(0xffffb452)
                    oval(ink,eye,0f,17f,20f)
                    drawOval(Brush.verticalGradient(listOf(ink,iris),-4f,9f),Offset(eye-7.5f,-8f),Size(15f,17f))
                    val gaze = if (room == PetCare.FEED) 1.5f else 0f
                    dot(Color(0xff302431),eye+wave,gaze-1f,5.9f)
                    dot(Color(0xfffffae8),eye-2.7f,gaze-3,2.8f)
                    dot(Color.White,eye+3f,gaze+4,1.1f)
                }
                drawOval(Brush.radialGradient(listOf(rose.copy(alpha=.68f),rose.copy(alpha=0f)),
                    Offset(side*31f,10f),10f),Offset(side*31f-10f,5f),Size(20f,10f))
                for(i in 0..1)hair(Color(0xaaffebd4),side*36f,8f+5*i,side*53f,6f+10*i,.9f)
            }
            oval(rose,0f,7f,7f,4f)
            for(i in listOf(-1,1))arc(ink,i*4f,10f,8f,7f,0f,180f,1.3f)
            if (eat) oval(rose, 0f, 16f, 6f, 5f + 3 * fast)
        }
        if (sleepy) {
            drawPath(Path().apply { moveTo(39f,103f); quadraticBezierTo(67f,121f,104f,105f) },
                fur, style = Stroke(17f * ease, cap = StrokeCap.Round))
            for (i in 0..2) {
                val f = (progress * 2 + i / 3f) % 1
                val z = milk.copy(alpha = sin(f * PI.toFloat()) * ease)
                val left = 127f + f * 21f
                val top = 50f - f * 46f
                val d = 5f + f * 8f
                hair(z, left, top, left + d, top, 2.5f)
                hair(z, left + d, top, left, top + d, 2.5f)
                hair(z, left, top + d, left + d, top + d, 2.5f)
            }
        }
        if (room == PetCare.BATH) {
            // 让泡沫沿胸口轻微起伏，遮住水面裁切线。
            for (i in 0..16) {
                val fx = 26f + i * 6.5f
                val fy = 98f + sin(i * 2.7f + t * 2f * PI.toFloat()) * (1.2f + ease)
                val radius = 4.8f + i % 3 + ease * 1.8f
                dot(Color(0xb5c0f6f2), fx, fy, radius)
                arc(Color(0xe6ffffff), fx, fy, radius * 2, radius * 2, 191f, 120f, 1.2f)
            }
        }
        if (bath) {
            for (i in 0 until 12) {
                val f = (progress * 2 + i / 12f) % 1
                val center = Offset(83f + (if (i % 2 == 0) 1 else -1) * (50f + 19f * sin(i * 2f + f)), 106f - f * 104f)
                val radius = 3f + i % 6
                val opacity = ease * sin(f * PI.toFloat())
                drawCircle(Color(0xffb1f5ff), radius, center, alpha = opacity * .52f)
                drawCircle(Color.White, radius, center, alpha = opacity, style = Stroke(1f))
                drawCircle(Color.White, radius * .24f, center - Offset(radius * .32f, radius * .36f), alpha = opacity)
            }
        }
    }
}

private fun starPath(cx:Float,cy:Float,outer:Float,inner:Float):Path {
    val path=Path()
    for(i in 0 until 10) {
        val angle=(-90f+i*36f)*Math.PI.toFloat()/180f
        val radius=if(i%2==0)outer else inner
        val px=cx+radius*kotlin.math.cos(angle.toDouble()).toFloat()
        val py=cy+radius*kotlin.math.sin(angle.toDouble()).toFloat()
        if(i==0)path.moveTo(px,py)else path.lineTo(px,py)
    }
    path.close();return path
}
