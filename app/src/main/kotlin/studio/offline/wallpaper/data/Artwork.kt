package studio.offline.wallpaper.data

import android.graphics.*
import androidx.core.graphics.createBitmap
import studio.offline.wallpaper.domain.*
import kotlin.math.*
import kotlin.random.Random

/** Seeded artwork. Each design is drawn only when a thumbnail or wallpaper is requested. */
object Artwork {
    fun draw(art: Art, width: Int, height: Int): Bitmap {
        val output = createBitmap(width,height)
        val c = Canvas(output)
        if (art.motif==Motif.COLOR) {
            val p=Paint().apply {
                shader=LinearGradient(0f,0f,width*.32f,height.toFloat(),art.top,art.bottom,Shader.TileMode.CLAMP)
            }
            c.drawRect(0f,0f,width.toFloat(),height.toFloat(),p)
            return output
        }
        val w=1000f
        val h=height*w/width
        c.scale(width/w,width/w)
        val p=Paint(Paint.ANTI_ALIAS_FLAG)
        val rng=Random(713+art.motif.ordinal)
        fun color(hex:Int) = hex or (0xff shl 24)
        fun solid(hex:Int) { p.shader=null; p.color=color(hex) }
        fun gradient(y:Float, until:Float,vararg values:Int) {
            p.color=Color.WHITE
            p.shader=LinearGradient(0f,y,0f,until,values.map(::color).toIntArray(),null,Shader.TileMode.CLAMP)
        }
        fun sky(vararg values:Int) {
            gradient(0f,h*.82f,*values); c.drawRect(0f,0f,w,h,p)
        }
        fun sun(x:Float,y:Float,r:Float,tint:Int,halo:Int) {
            p.shader=RadialGradient(x,y,r*2.8f,color(halo) and 0x5fffffff,color(halo) and 0xffffff,Shader.TileMode.CLAMP)
            c.drawCircle(x,y,r*2.8f,p)
            solid(tint);c.drawCircle(x,y,r,p)
        }
        fun range(base:Float,amp:Float,phase:Float,top:Int,bottom:Int,rough:Float=1f,trees:Boolean=false) {
            val path=Path(); path.moveTo(-5f,h+10f)
            var noise=0f
            for(i in -5..1005 step 2) {
                val x=i.toFloat()
                noise=(noise*.94f+(rng.nextFloat()-.5f)*3.5f)*rough.coerceAtMost(1f)
                val y=h*base + h*amp*(
                    .68f*sin(x*.0056f+phase)+.2f*sin(x*.0102f-phase*1.9f)+
                    rough*(.087f*sin(x*.025f+phase)+.05f*sin(x*.052f-phase)+.017f*sin(x*.094f+phase)))+noise
                path.lineTo(x,y)
                if(trees && rng.nextFloat()>.56f){
                    val heightOfTree=(rng.nextFloat()*28f+4f)*min(1.3f, h/1200f)
                    path.lineTo(x+heightOfTree*.16f,y-heightOfTree)
                    path.lineTo(x+heightOfTree*.32f,y+4f)
                }
            }
            path.lineTo(1005f,h+10);path.close()
            gradient(h*(base-amp),h*(base+amp*1.7f),top,bottom)
            c.drawPath(path,p)
        }
        fun stars() {
            p.shader=null
            repeat(140) {
                p.color=Color.argb(rng.nextInt(45,210),240,245,255)
                c.drawCircle(rng.nextFloat()*w,rng.nextFloat()*.56f*h,rng.nextFloat()*1.55f+.35f,p)
            }
        }
        fun water(y:Float, top:Int, bottom:Int, light:Int, x:Float) {
            gradient(y,h,top,bottom); c.drawRect(0f,y,w,h,p)
            p.shader=null
            repeat(800) {
                val a=rng.nextFloat()
                val rx=x+((rng.nextFloat()-.5f)*4*min(1f,a*5+.3f))*(a*105+52)
                val ry=y+(h-y)*a
                p.color=(light and 0xffffff) or (rng.nextInt(20,130) shl 24)
                c.drawRect(rx,ry,rx+rng.nextFloat()*32+2,ry+rng.nextFloat()*2.0f+.5f,p)
            }
        }
        val r=min(130f,h*.115f)
        when(art.motif) {
            Motif.RIDGES -> {
                sky(0x477c86,0x97bfbb,0xfdd5a1,0xffae75)
                sun(651f,h*.369f,r,0xfff4cf,0xffda85)
                range(.484f,.097f,4.44f,0xdda174,0xf6cb99)
                range(.526f,.079f,1.23f,0xbc7862,0xe4a274)
                range(.565f,.12f,-1.7f,0x616979,0xa18b76)
                range(.619f,.099f,1.24f,0x355964,0x739087)
                water(h*.668f,0xeecc98,0x236372,0xfff6c7,657f)
                range(.754f,.116f,-1.64f,0x25525a,0x122f3a,.93f,true)
                range(.87f,.105f,1.18f,0x173f46,0x0b262f,.88f,true)
            }
            Motif.COVE -> {
                sky(0x2060a0,0x83c5e4,0xffe4c1)
                sun(340f,h*.337f,r*.83f,0xfff9db,0xffd9a1)
                range(.493f,.1f,.1f,0x709eae,0xb9d1c4)
                range(.51f,.085f,-2.1f,0x2a6982,0x6faba9)
                water(.54f*h,0x8eded4,0x085276,0xfffcd9,335f)
                range(.66f,.17f,1.43f,0x1e6a77,0x13566d,.65f)
                range(.84f,.22f,-1.51f,0x174251,0x063451,.72f)
            }
            Motif.DUNES -> {
                sky(0xdf6e51,0xffb77d,0xffe4ad)
                sun(365f,h*.316f,r*1.17f,0xffedb0,0xffcc7e)
                range(.444f,.064f,1.54f,0xe08b56,0xffbf6b,0f)
                range(.55f,.13f,-1.46f,0xb54831,0xf98d45,0f)
                range(.618f,.13f,1.09f,0xfb9d51,0xffd58a,0f)
                range(.695f,.123f,3.03f,0x8e2d2c,0xea6939,0f)
                range(.806f,.115f,5.31f,0x541632,0xb5392d,0f)
                range(.93f,.09f,.7f,0x451633,0x220f26,0f)
            }
            Motif.NIGHT -> {
                sky(0x111730,0x453265,0xac7892,0xffae80); stars()
                sun(682f,h*.294f,r*.68f,0xffe5be,0xffab8b)
                range(.50f,.138f,0f,0x926289,0xd69295)
                range(.572f,.105f,-1.7f,0x514679,0xa97a92)
                water(h*.635f,0xe5a18f,0x212751,0xffcea1,678f)
                range(.768f,.15f,1.33f,0x353356,0x292144,.88f,true)
                range(.855f,.094f,-.97f,0x20203e,0x0c132a,.86f,true)
            }
            Motif.FOREST -> {
                sky(0x76aeab,0xdbe8cd,0xf2f1ce)
                sun(440f,h*.268f,r*.87f,0xffffe6,0xfffbcf)
                range(.392f,.095f,1.9f,0x83a596,0xe6e5bd,.89f,true)
                range(.509f,.155f,4.42f,0x467b70,0x95bf9d,.95f,true)
                range(.593f,.126f,.82f,0x316858,0x84b1a0,.88f,true)
                range(.69f,.105f,3.65f,0x1f544c,0x87aba1,.95f,true)
                range(.815f,.172f,1.4f,0x143a36,0x315b47,1f,true)
                range(.894f,.132f,-1.64f,0x0b312c,0x092923,1f,true)
            }
            Motif.ORBIT -> {
                sky(0x172039,0x09252f,0x247469);stars()
                sun(500f,h*.414f,r*2.43f,0xffb464,0xff8756)
                gradient(h*.15f,h*.68f,0x16213e,0x243a4e,0x114c54)
                c.drawCircle(466f,h*.394f,r*2.29f,p)
                range(.693f,.076f,.55f,0x578e80,0x24404c,.73f)
                range(.82f,.147f,4.68f,0x173f48,0x081925,.75f)
            }
            else -> Unit
        }
        return output
    }
}

fun Placement.matrix(srcW: Int, srcH: Int, w: Int, h: Int): Matrix {
    val (sw,sh) = if (quarterTurns%2 == 0) srcW to srcH else srcH to srcW
    val a = w.toFloat()/sw
    val b = h.toFloat()/sh
    val scale = (if (fit==Fit.FILL) max(a,b) else min(a,b))*zoom.coerceIn(1f,5f)
    val dx = max(0f, sw*scale - w)*(.5f-x)
    val dy = max(0f, sh*scale - h)*(.5f-y)
    return Matrix().apply {
        postTranslate(-srcW/2f,-srcH/2f)
        postRotate(quarterTurns*90f)
        postScale(if(mirror) -scale else scale,if(flip) -scale else scale)
        postTranslate(w/2f+dx,h/2f+dy)
    }
}

fun place(bitmap: Bitmap, w: Int, h: Int, placement: Placement): Bitmap {
    val out=createBitmap(w,h)
    val canvas=Canvas(out)
    canvas.drawColor(placement.background or Color.BLACK)
    val s=1f-placement.dim.coerceIn(0f,1f)
    val warmth=placement.warmth.coerceIn(-1f,1f)
    val colors=ColorMatrix().apply {
        setSaturation(if(placement.gray) 0f else 1f)
        postConcat(ColorMatrix().apply { setScale(s*(1f+.16f*warmth),s,s*(1f-.16f*warmth),1f) })
    }
    val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { colorFilter=ColorMatrixColorFilter(colors) }
    canvas.drawBitmap(bitmap,placement.matrix(bitmap.width,bitmap.height,w,h),paint)
    return out
}
