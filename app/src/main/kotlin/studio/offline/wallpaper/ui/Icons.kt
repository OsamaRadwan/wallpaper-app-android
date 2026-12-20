package studio.offline.wallpaper.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import studio.offline.wallpaper.*
import studio.offline.wallpaper.data.*
import studio.offline.wallpaper.domain.*
import studio.offline.wallpaper.domain.Target
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*

enum class Glyph(val d:String) {
    HOME("M3 11 L12 3 L21 11 V20 Q21 21 20 21 H15 V15 H9 V21 H4 Q3 21 3 20 Z"),
    LOCK("M6 10 H18 Q20 10 20 12 V19 Q20 21 18 21 H6 Q4 21 4 19 V12 Q4 10 6 10 Z M7 10 V8 A5 5 0 0 1 17 8 V10 M12 14 V17"),
    BOTH("M10 3 H18 Q20 3 20 5 V17 Q20 19 18 19 H10 Q8 19 8 17 V5 Q8 3 10 3 Z M4 7 V19 Q4 22 7 22 H16 M13 16 H15"),
    STUDIO("M5 3 H19 Q21 3 21 5 V19 Q21 21 19 21 H5 Q3 21 3 19 V5 Q3 3 5 3 Z M3 17 L9 10 L14 16 L17 13 L21 18 M14 8 A1.5 1.5 0 1 0 17 8 A1.5 1.5 0 1 0 14 8"),
    LIBRARY("M3 5 Q3 3 5 3 H10 V10 H3 Z M14 3 H19 Q21 3 21 5 V10 H14 Z M14 14 H21 V19 Q21 21 19 21 H14 Z M3 14 H10 V21 H5 Q3 21 3 19 Z"),
    CLOCK("M3 12 A9 9 0 1 1 21 12 A9 9 0 1 1 3 12 M12 7 V12 L16 14"),
    ROTATE("M4 9 A8.6 8.6 0 0 1 19.5 7 L21 9 M21 4 V9 H16 M20 15 A8.6 8.6 0 0 1 4.5 17 L3 15 M3 20 V15 H8"),
    SLIDERS("M3 6 H11 M16 6 H21 M3 18 H8 M13 18 H21 M3 12 H5 M10 12 H21 M11 6 A2.5 2.5 0 1 0 16 6 A2.5 2.5 0 1 0 11 6 M5 12 A2.5 2.5 0 1 0 10 12 A2.5 2.5 0 1 0 5 12 M8 18 A2.5 2.5 0 1 0 13 18 A2.5 2.5 0 1 0 8 18"),
    SETTINGS("M11 2 H13 L14 4.5 L17 6 L19.5 5.5 L22 9 L20 11 V13 L22 15 L19.5 18.5 L17 18 L14 19.5 L13 22 H11 L10 19.5 L7 18 L4.5 18.5 L2 15 L4 13 V11 L2 9 L4.5 5.5 L7 6 L10 4.5 Z M8.5 12 A3.5 3.5 0 1 0 15.5 12 A3.5 3.5 0 1 0 8.5 12"),
    PLUS("M4 12 H20 M12 4 V20"), MINUS("M4 12 H20"),
    HEART("M12 21 C10 19 2 14 2 8.5 C2 3 8 1 12 6 C16 1 22 3 22 8.5 C22 14 14 19 12 21 Z"),
    EXPAND("M4 10 V4 H10 M14 4 H20 V10 M20 14 V20 H14 M10 20 H4 V14"),
    FOLDER("M2 7 V6 Q2 4 4 4 H9 L12 7 H20 Q22 7 22 9 V18 Q22 20 20 20 H4 Q2 20 2 18 Z M2 10 H22"),
    EDIT("M4 16 L16 4 Q18 2 20 4 Q22 6 20 8 L8 20 L3 21 Z M14 6 L18 10"),
    TICK("M4 12 L9 17 L20 6"), CHEVRON("M9 5 L16 12 L9 19"),
    DOWN("M5 9 L12 16 L19 9"), CLOSE("M5 5 L19 19 M19 5 L5 19"),
    BACK("M20 12 H4 M11 5 L4 12 L11 19"), ARROW("M4 12 H20 M13 5 L20 12 L13 19"),
    PLAY("M7 4 L20 12 L7 20 Z"), PAUSE("M8 5 V19 M16 5 V19"),
    NEXT("M5 5 L15 12 L5 19 Z M19 5 V19"), PREV("M19 5 L9 12 L19 19 Z M5 5 V19"),
    SOUND("M3 9 H7 L12 4 V20 L7 15 H3 Z M16 9 Q19 12 16 15 M19 6 Q25 12 19 18"),
    MUTE("M3 9 H7 L12 4 V20 L7 15 H3 Z M16 9 L22 15 M22 9 L16 15"),
    PIN("M8 3 H16 M9 3 L8 11 L5 14 V15 H19 V14 L16 11 L15 3 M12 15 V22"),
    COLOR("M3 12 A9 9 0 1 1 21 12 Q21 16 17 15 Q12 14 14 19 Q15 22 10 21 A9 9 0 0 1 3 12 M7 11 V10 M11 7 V6 M16 8 V9"),
    STAR("M12 2 L15 9 L22 10 L17 15 L18 22 L12 18 L6 22 L7 15 L2 10 L9 9 Z"),
    COPY("M10 8 H19 Q21 8 21 10 V19 Q21 21 19 21 H10 Q8 21 8 19 V10 Q8 8 10 8 Z M4 16 H3 V5 Q3 3 5 3 H15 V4"),
    SEARCH("M3 10 A7 7 0 1 1 17 10 A7 7 0 1 1 3 10 M15 15 L21 21"),
    LIST("M4 6 H5 M9 6 H21 M4 12 H5 M9 12 H21 M4 18 H5 M9 18 H21"),
    TRASH("M3 6 H21 M9 6 V3 H15 V6 M6 6 L7 21 H17 L18 6 M10 10 V17 M14 10 V17"),
    DOTS("M5 12 H5.2 M12 12 H12.2 M19 12 H19.2"),
    INFO("M3 12 A9 9 0 1 1 21 12 A9 9 0 1 1 3 12 M12 11 V16 M12 7 V7.5"),
    SUN("M7 12 A5 5 0 1 1 17 12 A5 5 0 1 1 7 12 M12 2 V4 M12 20 V22 M2 12 H4 M20 12 H22 M5 5 L6.5 6.5 M17.5 17.5 L19 19 M5 19 L6.5 17.5 M17.5 6.5 L19 5"),
    LEAF("M4 21 L15 10 M6 19 Q1 7 13 6 Q20 5 21 3 Q23 22 6 19 Z"),
    SAVE("M3 16 V19 Q3 21 5 21 H19 Q21 21 21 19 V16 M12 3 V16 M6 10 L12 16 L18 10"),
    UP("M3 16 V19 Q3 21 5 21 H19 Q21 21 21 19 V16 M12 16 V3 M6 9 L12 3 L18 9"),
    FLIP("M12 2 V22 M8 5 L2 18 H8 Z M16 5 L22 18 H16 Z"),
    UNDO("M4 10 H14 Q21 10 21 18 M10 4 L4 10 L10 16"),
    REDO("M20 10 H10 Q3 10 3 18 M14 4 L20 10 L14 16")
}

@Composable
fun Mark(icon:Glyph, color:Color=LocalContentColor.current, size:Int=22, fill:Boolean=false, description:String?=null) {
    val path=remember(icon) { PathParser().parsePathString(icon.d).toPath() }
    val mirror=LocalLayoutDirection.current==LayoutDirection.Rtl && icon in setOf(Glyph.BACK,Glyph.CHEVRON,Glyph.ARROW)
    Canvas(Modifier.size(size.dp).then(if(description!=null) Modifier.semantics { contentDescription=description } else Modifier)) {
        val s=this.size.width/24f
        withTransform({ scale(if(mirror) -s else s,s,androidx.compose.ui.geometry.Offset.Zero)
            if(mirror) translate(-24f,0f) }) {
            if(fill) drawPath(path,color)
            drawPath(path,color,style=Stroke(if(icon==Glyph.DOTS) 3.5f else 1.85f,cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
    }
}
