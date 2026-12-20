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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material3.MaterialTheme as M

val Ink=Color(0xFF142D2A)
val Muted=Color(0xFF526B65)
val Accent=Color(0xFF096455)
val Soft=Color(0xFFD9F0E6)
val Base=Color(0xFFF7F9F6)
val Lines=Color(0xFFDCE6E1)
val Danger=Color(0xFFA3392E)
val Paper=Color.White
val Warm=Color(0xFFFFC88F)
val Skin=lightColorScheme(primary=Accent, onPrimary=Paper, primaryContainer=Soft,onPrimaryContainer=Ink,
    secondary=Accent,secondaryContainer=Soft,onSecondaryContainer=Ink,surface=Paper,onSurface=Ink,
    background=Base,onBackground=Ink,surfaceVariant=Color(0xffedf3ef),onSurfaceVariant=Muted,
    surfaceContainer=Paper,surfaceContainerHigh=Base,surfaceContainerHighest=Lines,outline=Muted,outlineVariant=Lines,error=Danger)
val LocalArabic=staticCompositionLocalOf { false }
@Composable fun t(en:String,ar:String) = if(LocalArabic.current) ar else en
@Composable fun targetText(target:Target)=when(target) {
    Target.HOME->t("Home","الرئيسية")
    Target.LOCK->t("Lock","القفل")
    Target.BOTH->t("Both","كلاهما")
}
fun targetGlyph(target:Target) = when(target) { Target.HOME->Glyph.HOME; Target.LOCK->Glyph.LOCK; Target.BOTH->Glyph.BOTH }
@Composable fun Album.label()=when {
    id=="starter" && name=="Landscapes" -> t("Landscapes","مناظر طبيعية")
    id=="personal" && name=="My collection" -> t("My collection","مجموعتي")
    else -> name
}
@Composable fun Media.label()=if (!LocalArabic.current) name else when(art?.motif) {
    Motif.RIDGES -> "قمم مشمسة"
    Motif.COVE -> "خليج أزرق"
    Motif.DUNES -> "كثبان ذهبية"
    Motif.NIGHT -> "حلول الليل"
    Motif.FOREST -> "ضباب الصنوبر"
    Motif.ORBIT -> "الكسوف"
    else -> name
}
@Composable fun modeLabel(mode:Mode) = when(mode) {
    Mode.FIXED -> t("Fixed","ثابت")
    Mode.MANUAL -> t("Manual","يدوي")
    Mode.SHUFFLE -> t("Shuffle","عشوائي")
    Mode.ORDERED -> t("In order","بالترتيب")
}
@Composable fun policyLabel(policy:Policy)=when(policy) {
    Policy.MIXED -> t("Images & videos","صور وفيديو")
    Policy.IMAGES -> t("Images","صور")
    Policy.VIDEOS -> t("Videos","فيديو")
    Policy.POSTERS -> t("Stills & posters","صور ولقطات ثابتة")
}
@Composable fun shortTime(seconds:Int):String = when {
    seconds%3600==0 -> t("${seconds/3600} hr","${seconds/3600} س")
    seconds%60==0 -> t("${seconds/60} min","${seconds/60} د")
    else -> t("$seconds sec","$seconds ث")
}
@Composable fun kindLabel(m:Media)=when(m.kind) {
    Kind.VIDEO-> t("Video","فيديو")
    Kind.IMAGE-> t("Photo","صورة")
    Kind.ART->if(m.art?.motif==Motif.COLOR) t("Color","لون") else t("Illustration","رسم")
}
@Composable fun issueText(i:Issue)=when(i) {
    Issue.NONE -> t("Ready","جاهز")
    Issue.MISSING -> t("File unavailable. Check source access.","الملف غير متاح. تحقق من صلاحية المصدر.")
    Issue.POWER -> t("Motion is paused to save power.","توقفت الحركة لتوفير الطاقة.")
    Issue.HDR -> t("HDR clip. Using a still frame.","فيديو HDR. سيتم عرض لقطة ثابتة.")
    Issue.CORRUPT,Issue.PROTECTED -> t("This file cannot be opened.","لا يمكن فتح هذا الملف.")
    Issue.ANIMATED -> t("Animation is shown as a still.","ستظهر الصورة المتحركة كلقطة ثابتة.")
    Issue.AUDIO -> t("This audio track cannot play.","لا يمكن تشغيل هذا المسار الصوتي.")
    Issue.NO_HARDWARE -> t("No compatible hardware decoder. Showing a poster.","لا يتوفر فك ترميز مدعوم. ستظهر لقطة ثابتة.")
    Issue.TOO_LARGE -> t("Above the motion limit. Showing a poster.","يتجاوز حد التشغيل. ستظهر لقطة ثابتة.")
    Issue.FORMAT -> t("Playback unavailable. Try a still frame.","التشغيل غير متاح. جرب لقطة ثابتة.")
}

@Composable fun Label(text:String,modifier:Modifier=Modifier,weight:FontWeight=FontWeight.Medium,
                      size:Int=15,color:Color=Ink,lines:Int=Int.MAX_VALUE,align:TextAlign?=null) {
    Text(text,modifier,color,fontSize=size.sp,lineHeight=(size*1.33f).sp,fontWeight=weight,
        fontFamily=FontFamily.SansSerif,letterSpacing=if(size>=24) (-.65).sp else 0.sp,
        maxLines=lines,overflow=TextOverflow.Ellipsis,textAlign=align)
}
@Composable fun Note(text:String,modifier:Modifier=Modifier,color:Color=Muted)=
    Label(text,modifier,FontWeight.Normal,14,color)
@Composable fun IconTap(icon:Glyph,label:String,onClick:()->Unit,background:Color=Color.Transparent,
                        tint:Color=Ink,fill:Boolean=false,enabled:Boolean=true,size:Int=22) {
    IconButton(onClick,Modifier.size(48.dp),enabled=enabled) {
        Box(Modifier.size(40.dp).background(background,CircleShape),contentAlignment=Alignment.Center) {
            Mark(icon,if(enabled)tint else Muted.copy(.45f),size,fill,label)
        }
    }
}
@Composable fun ActionButton(label:String,onClick:()->Unit,modifier:Modifier=Modifier,icon:Glyph?=null,
                             primary:Boolean=true,enabled:Boolean=true,danger:Boolean=false) {
    val fg=when { !enabled -> Muted;primary->Paper;danger->Danger;else->Ink }
    val bg=when { !enabled -> Lines;!primary->Paper;danger->Danger;else->Accent }
    Row(modifier.heightIn(min=52.dp).clip(RoundedCornerShape(17.dp)).background(bg)
        .then(if(primary) Modifier else Modifier.border(1.dp,Lines,RoundedCornerShape(17.dp)))
        .clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        .padding(horizontal=14.dp,vertical=12.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally)) {
        if(icon!=null) Mark(icon,fg,19)
        Label(label,weight=FontWeight.SemiBold,color=fg,align=TextAlign.Center)
    }
}
@Composable fun TitleBar(title:String,back:(()->Unit)?=null, end:@Composable RowScope.()->Unit={}) {
    Row(Modifier.fillMaxWidth().padding(start=if(back==null)20.dp else 7.dp,end=14.dp,top=10.dp,bottom=12.dp)
        .heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
        if(back!=null) IconTap(Glyph.BACK,t("Back","رجوع"),back)
        Label(title,Modifier.weight(1f),FontWeight.Bold,if(back==null)29 else 22,lines=2)
        end()
    }
}
@Composable fun Section(title:String, action:String?=null, click:()->Unit={}) {
    Row(Modifier.fillMaxWidth().heightIn(min=38.dp),verticalAlignment=Alignment.CenterVertically) {
        Label(title,Modifier.weight(1f),FontWeight.SemiBold,19)
        if(action!=null) TextButton(onClick=click,contentPadding=PaddingValues(horizontal=4.dp)) {
            Label(action,size=14,color=Accent,weight=FontWeight.SemiBold); Spacer(Modifier.width(4.dp)); Mark(Glyph.CHEVRON,Accent,15)
        }
    }
}
@Composable fun Panel(modifier:Modifier=Modifier,pad:Int=16,content:@Composable ColumnScope.()->Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp)).background(Paper)
        .border(1.dp,Lines,RoundedCornerShape(21.dp)).padding(pad.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
}
@Composable fun ItemRowUi(title:String, hint:String?=null, icon:Glyph?=null, onClick:(()->Unit)?=null,
                          end:@Composable RowScope.()->Unit={ if(onClick!=null) Mark(Glyph.CHEVRON,Muted,17) }) {
    Row(Modifier.fillMaxWidth().heightIn(min=50.dp)
        .then(if(onClick!=null) Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick=onClick) else Modifier)
        .padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        if(icon!=null) Box(Modifier.size(39.dp).background(Soft,RoundedCornerShape(13.dp)),contentAlignment=Alignment.Center) {
            Mark(icon,Accent,21)
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Label(title,weight=FontWeight.SemiBold,size=16)
            if(!hint.isNullOrEmpty()) Note(hint)
        }
        end()
    }
}
@Composable fun Toggle(label:String,value:Boolean,info:String?=null,enabled:Boolean=true,set:(Boolean)->Unit) {
    ItemRowUi(label,info,onClick=if(enabled) {{set(!value)}} else null) {
        Switch(checked=value,onCheckedChange=null,enabled=enabled,modifier=Modifier.semantics { contentDescription=label })
    }
}
@Composable fun <T> Segments(items:List<T>, value:T, label:@Composable (T)->String,
                          icon:((T)->Glyph)?=null, choose:(T)->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(Color(0xffe8efeb)).padding(4.dp),
        verticalAlignment=Alignment.CenterVertically) {
        items.forEach { item ->
            val selected=item==value
            val ink=if(selected) Accent else Muted
            Row(Modifier.weight(1f).heightIn(min=43.dp).clip(RoundedCornerShape(13.dp))
                .background(if(selected) Paper else Color.Transparent).semantics { this.selected=selected }
                .clickable(role=Role.RadioButton) { choose(item) }.padding(4.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp,Alignment.CenterHorizontally)) {
                if(icon!=null) Mark(icon(item),ink,18)
                Label(label(item),weight=if(selected)FontWeight.Bold else FontWeight.Medium,size=14,color=ink,align=TextAlign.Center)
            }
        }
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable fun <T> Choices(values:List<T>, selected:T?,label:@Composable (T)->String,onSelect:(T)->Unit) {
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        values.forEach { x ->
            val chosen=x==selected
            Row(Modifier.heightIn(min=46.dp).clip(RoundedCornerShape(14.dp))
                .background(if(chosen)Soft else Base).border(1.dp,if(chosen)Accent else Lines,RoundedCornerShape(14.dp))
                .semantics { this.selected=chosen }.clickable(role=Role.RadioButton) { onSelect(x) }
                .padding(horizontal=13.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                Label(label(x),color=if(chosen) Accent else Ink,size=14,weight=if(chosen)FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}
@Composable fun Scale(title:String,value:Float,range:ClosedFloatingPointRange<Float>,suffix:String,
                      steps:Int=0,changed:(Float)->Unit) {
    Column {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Label(title,Modifier.weight(1f));Label(suffix,color=Accent,weight=FontWeight.SemiBold)
        }
        Slider(value.coerceIn(range.start,range.endInclusive),changed,Modifier.fillMaxWidth().semantics {
            contentDescription=title
        },valueRange=range,steps=steps)
    }
}
@Composable fun Page(title:String,back:()->Unit,action:@Composable RowScope.()->Unit={},content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxSize()) {
        TitleBar(title,back,action)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
            .padding(start=20.dp,end=20.dp,bottom=34.dp),verticalArrangement=Arrangement.spacedBy(14.dp),content=content)
    }
}
@Composable fun Confirm(title:String,body:String,accept:String,close:()->Unit,proceed:()->Unit) {
    AlertDialog(onDismissRequest=close,title={Label(title,size=22,weight=FontWeight.SemiBold)},
        text={Note(body)},confirmButton={TextButton(onClick=proceed){Text(accept)}},
        dismissButton={TextButton(onClick=close){Text(t("Cancel","إلغاء"))}})
}
@Composable fun NameDialog(title:String,initial:String,close:()->Unit,save:(String)->Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest=close,title={Label(title,size=21)},
        text={OutlinedTextField(name,{name=it.take(80)},singleLine=true,label={Text(t("Name","الاسم"))})},
        dismissButton={TextButton(onClick=close){Text(t("Cancel","إلغاء"))}},
        confirmButton={TextButton(enabled=name.isNotBlank(),onClick={save(name.trim())}){Text(t("Save","حفظ"))}})
}
