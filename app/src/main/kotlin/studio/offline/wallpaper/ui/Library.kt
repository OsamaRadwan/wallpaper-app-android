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
import androidx.compose.foundation.lazy.grid.*
import studio.offline.wallpaper.domain.Shape
import androidx.compose.ui.semantics.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import studio.offline.wallpaper.domain.State as SourceState

@OptIn(ExperimentalFoundationApi::class,ExperimentalMaterial3Api::class)
@Composable fun LibraryPage() {
    val ui=LocalUi.current
    val w=LocalWorld.current
    val p=LocalPlan
    val current=w.album(p.album) ?: w.lib.albums.first()
    val grid=LocalPrefs.current.grid
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var advanced by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var shape by remember { mutableStateOf(Shape.ALL) }
    var maxDuration by remember { mutableIntStateOf(0) }
    var onlyCompatible by remember { mutableStateOf(false) }
    val details=remember(current.id) { mutableStateMapOf<String,Info>() }
    val albumScroll=rememberLazyListState()
    LaunchedEffect(current.id) {
        ui.app.sources.refreshStale(current.id)
        val index=w.lib.albums.indexOfFirst { it.id==current.id }
        if (index>1 || albumScroll.firstVisibleItemIndex>index) albumScroll.scrollToItem(index.coerceAtLeast(0))
    }
    val files=remember(w,current) { w.resolve(current.id,true) }
    val ready=remember(w,current) { w.resolve(current.id).map { it.key }.toSet() }
    val more=shape!=Shape.ALL || maxDuration!=0 || onlyCompatible
    LaunchedEffect(files,more) {
        if(more) for(m in files) if(m.revision !in details) details[m.revision]=ui.app.media.inspect(m)
    }
    val shown=files.filter { m ->
        (query.isBlank() || m.name.contains(query,true) || w.lib.tags[m.key]?.contains(query,true)==true) &&
            (if(filter==4) m.key in current.excluded else if(filter==5) m.key !in ready && m.key !in current.excluded else m.key in ready) &&
            (filter!=1 || m.key in w.lib.favorites) && (filter!=2 || !m.video) && (filter!=3 || m.video) &&
            (!more || details[m.revision]?.let { i ->
                (shape==Shape.ALL || i.shape==shape) && (maxDuration==0 || m.video && i.duration<=maxDuration*1000L) &&
                    (!onlyCompatible || i.motion)
            }==true)
    }
    fun choose(m:Media) {
        if (choosing) chosen=if(m.key in chosen) chosen-m.key else chosen+m.key
        else if(m.key in ready) ui.choose(m)
        else { ui.inspectKey=m.key; ui.go(Screen.DETAIL) }
    }
    Column(Modifier.fillMaxSize()) {
        TitleBar(t("Library","المكتبة")) {
            IconTap(if(grid)Glyph.LIST else Glyph.LIBRARY,t("Switch layout","تبديل العرض"),{ui.preference { it.copy(grid=!it.grid) }})
            TopAdd()
        }
        LazyVerticalGrid(columns=if(grid) GridCells.Adaptive(102.dp) else GridCells.Fixed(1),
            contentPadding=PaddingValues(start=18.dp,end=18.dp,bottom=28.dp),
            horizontalArrangement=Arrangement.spacedBy(9.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item(span={ GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement=Arrangement.spacedBy(11.dp)) {
                    LazyRow(state=albumScroll,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                        items(w.lib.albums,key={it.id}) { album ->
                            val active=album.id==current.id
                            Row(Modifier.heightIn(min=46.dp).clip(RoundedCornerShape(15.dp))
                                .background(if(active)Accent else Paper).border(1.dp,if(active) Accent else Lines,RoundedCornerShape(15.dp))
                                .clickable { ui.setAlbum(album);chosen=emptySet();filter=0;choosing=false;query="" }
                                .padding(horizontal=13.dp),verticalAlignment=Alignment.CenterVertically) {
                                Label(album.label(),color=if(active)Paper else Ink,lines=1)
                            }
                        }
                        item { IconTap(Glyph.PLUS,t("New collection","مجموعة جديدة"),{ui.modal=Modal.NEW_ALBUM},Soft,Accent) }
                    }
                    val count=current.sourceIds.size
                    val unavailable=files.count { it.key !in ready && it.key !in current.excluded }
                    val scanning=current.sourceIds.count { w.source(it)?.status in setOf(SourceState.SCANNING,SourceState.PARTIAL) }
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Label(current.label(),size=20,weight=FontWeight.Bold)
                            Note(if(count==1) t("${ready.size} ready · 1 source","${ready.size} جاهزة · مصدر واحد")
                                else t("${ready.size} ready · $count sources","${ready.size} جاهزة · $count مصادر"))
                            if(scanning>0 || unavailable>0) Note(t("$scanning incomplete · $unavailable unavailable","$scanning غير مكتملة · $unavailable غير متاحة"))
                        }
                        IconTap(Glyph.FOLDER,t("Manage sources","إدارة المصادر"),{ ui.go(Screen.SOURCES) },Soft,Accent)
                        Box {
                            IconTap(Glyph.DOTS,t("Collection options","خيارات المجموعة"),{menu=true})
                            DropdownMenu(menu,{menu=false}) {
                                @Composable fun entry(text:String,action:()->Unit) {
                                    DropdownMenuItem(text={Text(text)},onClick={menu=false;action()})
                                }
                                entry(t("New collection","مجموعة جديدة")) { ui.modal=Modal.NEW_ALBUM }
                                entry(t("Select items","تحديد عناصر")) { choosing=true;chosen=emptySet() }
                                entry(t("Duplicate","تكرار")) {
                                    val copy=current.copy(id=newId(),name=current.name+" (2)")
                                    ui.change { it.copy(albums=it.albums+copy,draft=it.draft.copy(album=copy.id)) }
                                }
                                if(current.id!="starter") {
                                    entry(t("Rename","تغيير الاسم")) {ui.modal=Modal.RENAME}
                                    entry(if(current.enabled)t("Disable collection","تعطيل المجموعة") else t("Enable collection","تفعيل المجموعة")) {
                                        ui.change { it.replace(current.copy(enabled=!current.enabled)) }
                                    }
                                }
                                if(current.id!="starter" && current.id!="personal") entry(t("Delete collection","حذف المجموعة")) {ui.modal=Modal.DELETE_ALBUM}
                            }
                        }
                    }
                    if(current.sourceIds.any { id -> w.source(id)?.status in setOf(SourceState.MISSING,SourceState.TRANSIENT,SourceState.BAD) }) {
                        ItemRowUi(t("Reconnect sources","إعادة ربط المصادر"),
                            t("Choose the missing files or folders again.","اختر الملفات أو المجلدات المفقودة مجددًا."),Glyph.FOLDER,{ui.go(Screen.SOURCES)})
                    }
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(query,{query=it},modifier=Modifier.weight(1f),singleLine=true,shape=RoundedCornerShape(17.dp),
                            placeholder={Text(t("Search names or tags","ابحث بالاسم أو الوسم"))},
                            leadingIcon={Mark(Glyph.SEARCH,Muted,19)},
                            colors=OutlinedTextFieldDefaults.colors(unfocusedBorderColor=Lines,unfocusedContainerColor=Paper))
                        IconTap(Glyph.SLIDERS,t("Filters","عوامل التصفية"),{advanced=!advanced},if(advanced||more)Soft else Paper,Accent)
                    }
                    if(advanced) Panel {
                        Label(t("Orientation","الاتجاه"))
                        Choices(Shape.entries,shape,{ when(it) {
                            Shape.ALL -> t("All","الكل")
                            Shape.PORTRAIT -> t("Portrait","عمودي")
                            Shape.LANDSCAPE -> t("Landscape","أفقي")
                            Shape.SQUARE -> t("Square","مربع")
                        } }) { shape=it }
                        Label(t("Video duration","مدة الفيديو"))
                        Choices(listOf(0,15,30,60,300),maxDuration,{if(it==0)t("Any","أي مدة") else "≤ "+shortTime(it)}) { maxDuration=it }
                        Toggle(t("Compatible only","متوافقة فقط"),onlyCompatible) { onlyCompatible=it }
                    }
                    val modes=listOf(t("All","الكل"),t("Favorites","المفضلة"),t("Images","صور"),t("Videos","فيديو"),
                        t("Excluded","مستبعدة"),t("Unavailable","غير متاحة"))
                    LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        items(modes.size) { i->
                            FilterChip(filter==i,{filter=i},label={Text(modes[i])},shape=CircleShape,
                                colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Soft))
                        }
                    }
                    if(choosing) Panel {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Label(t("${chosen.size} selected","${chosen.size} محددة"),Modifier.weight(1f))
                            TextButton(onClick={chosen=shown.map { it.key }.toSet()}) {Text(t("Select all","تحديد الكل"))}
                            IconTap(Glyph.CLOSE,t("Cancel","إلغاء"),{choosing=false;chosen=emptySet()})
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            val name=t("Selection","التحديد")+" "+(w.lib.albums.size+1)
                            ActionButton(t("Snapshot","مجموعة ثابتة"),{
                                val album=current.copy(id=newId(),name=name,only=chosen,excluded=emptySet())
                                ui.change { lib -> lib.copy(albums=lib.albums+album,
                                    draft=lib.draft.copy(album=album.id,selected=album.only!!.first(),mode=Mode.FIXED,asPoster=false)) }
                                choosing=false;filter=0;query=""
                            },Modifier.weight(1f),enabled=chosen.isNotEmpty())
                            ActionButton(if(filter==4)t("Restore","استعادة") else t("Exclude","استبعاد"), {
                                val updated=current.copy(excluded=if(filter==4) current.excluded-chosen else current.excluded+chosen)
                                ui.change { it.replace(updated) };choosing=false
                            },Modifier.weight(1f),primary=false,enabled=chosen.isNotEmpty())
                        }
                        Note(t("A snapshot keeps only the selected items.","المجموعة الثابتة تحتفظ بالعناصر المحددة فقط."))
                    }
                    if(shown.isEmpty()) Panel {
                        Label(if(files.isEmpty())t("Add local media","أضف وسائط محلية") else t("No matches","لا توجد نتائج"),size=18)
                        Note(if(more && details.size<files.size)t("Checking media…","جارٍ فحص الملفات…") else
                            t("Follow folders or choose individual files. Your originals stay untouched.",
                              "تابع المجلدات أو اختر ملفات منفردة. تظل ملفاتك الأصلية دون تغيير."))
                        ActionButton(t("Add media","إضافة وسائط"),{ui.add()},Modifier.fillMaxWidth(),Glyph.PLUS)
                    }
                }
            }
            items(shown,key={it.key}) { m->
                val selected=m.key in chosen && choosing
                val name=m.label()
                val detail=t("Details","التفاصيل")
                val touch=Modifier.combinedClickable(onClick={choose(m)},onLongClick={choosing=true;chosen=chosen+m.key})
                if(grid) Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(.73f).clip(RoundedCornerShape(17.dp)).then(touch)
                        .then(if(selected) Modifier.border(3.dp,Accent,RoundedCornerShape(17.dp)) else Modifier)) {
                        Picture(m,Modifier.fillMaxSize(),description=name)
                        Box(Modifier.align(Alignment.TopEnd)) { IconTap(if(selected)Glyph.TICK else Glyph.DOTS,detail+" "+name,
                            {if(choosing) choose(m) else {ui.inspectKey=m.key;ui.go(Screen.DETAIL)}},Color(0x66172E28),Paper,size=19) }
                        Row(Modifier.align(Alignment.BottomStart).padding(8.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            if(m.video) Mark(Glyph.PLAY,Paper,18,true)
                            if(m.key in w.lib.favorites) Mark(Glyph.HEART,Paper,18,true)
                        }
                    }
                    Label(name,Modifier.padding(horizontal=4.dp),size=13,lines=1)
                } else Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(if(selected)Soft else Paper)
                    .then(touch).padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Picture(m,Modifier.size(54.dp,65.dp).clip(RoundedCornerShape(10.dp)))
                    Column(Modifier.weight(1f)) {Label(name,lines=1);Note(kindLabel(m))}
                    IconTap(Glyph.INFO,detail+" "+name,{ui.inspectKey=m.key;ui.go(Screen.DETAIL)})
                }
            }
        }
    }
}
