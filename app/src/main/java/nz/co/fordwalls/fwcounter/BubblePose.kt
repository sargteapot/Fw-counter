package nz.co.fordwalls.fwcounter

import kotlin.math.*

internal fun normalizeAngle(degrees:Float):Float =
    if(!degrees.isFinite())0f else ((degrees%360f+540f)%360f)-180f

/** All dimensions are in dp; the gesture is measured in stable canvas coordinates. */
internal data class BubblePose(val id:String,val width:Float,val height:Float,val cx:Float,val cy:Float,val angle:Float){
    private fun rotated(x:Float,y:Float,degrees:Float):Pair<Float,Float>{
        val r=degrees*PI/180.0
        return Pair((x*cos(r)-y*sin(r)).toFloat(),(x*sin(r)+y*cos(r)).toFloat())
    }
    fun contains(x:Float,y:Float,round:Boolean):Boolean{
        val (lx,ly)=rotated(x-cx,y-cy,-angle)
        if(abs(lx)>width/2f||abs(ly)>height/2f)return false
        val short=min(width,height)
        val radius=if(round)short/2f else (short*.32f).coerceIn(min(16f,short/2f),36f).coerceAtMost(short/2f)
        val dx=(abs(lx)-(width/2f-radius)).coerceAtLeast(0f)
        val dy=(abs(ly)-(height/2f-radius)).coerceAtLeast(0f)
        return dx*dx+dy*dy<=radius*radius
    }
    internal fun bounded(cw:Float,ch:Float):BubblePose{
        val r=angle*PI/180.0;val c=abs(cos(r)).toFloat();val s=abs(sin(r)).toFloat()
        val ex=max(width/2f,(width*c+height*s)/2f)
        val ey=max(height/2f,(width*s+height*c)/2f)
        fun limit(v:Float,half:Float,total:Float)=if(half*2f>=total)total/2f else v.coerceIn(half,total-half)
        return copy(cx=limit(cx,ex,cw),cy=limit(cy,ey,ch))
    }
    fun gesture(focusX:Float,focusY:Float,panX:Float,panY:Float,zoom:Float,turn:Float,cw:Float,ch:Float):BubblePose{
        val safeZoom=if(zoom.isFinite()&&zoom>0f)zoom else 1f
        val newAngle=normalizeAngle(angle+turn)
        val radians=newAngle*PI/180.0
        val c=abs(cos(radians)).toFloat();val s=abs(sin(radians)).toFloat()
        val maxScale=minOf(400f/width,400f/height,cw/width,ch/height,
            cw/(width*c+height*s),ch/(width*s+height*c))
        val minScale=max(48f/width,48f/height)
        val factor=safeZoom.coerceIn(minScale,maxScale.coerceAtLeast(minScale))
        val (dx,dy)=rotated((cx-focusX)*factor,(cy-focusY)*factor,turn)
        return copy(width=(width*factor).coerceIn(48f,400f),height=(height*factor).coerceIn(48f,400f),
            cx=focusX+dx+panX,cy=focusY+dy+panY,angle=newAngle).bounded(cw,ch)
    }
    fun snapPosition(cw:Float,ch:Float):BubblePose {
        val nx=round(x(cw)*20f)/20f;val ny=round(y(ch)*20f)/20f
        return copy(cx=(cw-width).coerceAtLeast(0f)*nx+width/2f,cy=(ch-height).coerceAtLeast(0f)*ny+height/2f).bounded(cw,ch)
    }
    fun x(cw:Float)=if(cw>width)((cx-width/2f)/(cw-width)).coerceIn(0f,1f)else .5f
    fun y(ch:Float)=if(ch>height)((cy-height/2f)/(ch-height)).coerceIn(0f,1f)else .5f
    companion object {
        fun from(b:Bubble,cw:Float,ch:Float):BubblePose{
            val w=b.width.toFloat().coerceAtMost(cw);val h=b.height.toFloat().coerceAtMost(ch)
            return BubblePose(b.id,w,h,(cw-w)*b.x+w/2f,(ch-h)*b.y+h/2f,b.rotation)
        }
    }
}

internal data class MagneticAlignment(val pose:BubblePose,val guideX:Float?=null,val guideY:Float?=null)
internal data class SnapBounds(val left:Float,val top:Float,val right:Float,val bottom:Float)
internal fun BubblePose.visualBounds():SnapBounds {
    val r=angle*PI/180.0;val c=abs(cos(r)).toFloat();val s=abs(sin(r)).toFloat()
    val ex=(width*c+height*s)/2f;val ey=(width*s+height*c)/2f
    return SnapBounds(cx-ex,cy-ey,cx+ex,cy+ey)
}
/** Nearest edge/centre within a finite capture radius; never accumulate snapped coordinates. */
internal fun BubblePose.magnetize(others:List<BubblePose>,cw:Float,ch:Float,threshold:Float,angles:Boolean):MagneticAlignment{
    val nearestAngle=round(angle/15f)*15f
    val aligned=if(angles && abs(normalizeAngle(angle-nearestAngle))<=4f)copy(angle=normalizeAngle(nearestAngle)).bounded(cw,ch)else this
    val b=aligned.visualBounds()
    val xs=mutableListOf(0f,cw/2f,cw)
    val ys=mutableListOf(0f,ch/2f,ch)
    others.filter{it.id!=id}.forEach{p->
        val o=p.visualBounds()
        xs.addAll(listOf(o.left,p.cx,o.right))
        ys.addAll(listOf(o.top,p.cy,o.bottom))
    }
    fun nearest(edges:List<Float>,targets:List<Float>):Pair<Float,Float?>{
        var distance=threshold+0.001f;var shift=0f;var guide:Float?=null
        for(edge in edges)for(target in targets){
            val delta=target-edge
            if(abs(delta)<distance){distance=abs(delta);shift=delta;guide=target}
        }
        return if(distance<=threshold)Pair(shift,guide)else Pair(0f,null)
    }
    val (dx,gx)=nearest(listOf(b.left,aligned.cx,b.right),xs)
    val (dy,gy)=nearest(listOf(b.top,aligned.cy,b.bottom),ys)
    val result=aligned.copy(cx=aligned.cx+dx,cy=aligned.cy+dy).bounded(cw,ch)
    return MagneticAlignment(result,if(abs(result.cx-aligned.cx-dx)<.1f)gx else null,if(abs(result.cy-aligned.cy-dy)<.1f)gy else null)
}
