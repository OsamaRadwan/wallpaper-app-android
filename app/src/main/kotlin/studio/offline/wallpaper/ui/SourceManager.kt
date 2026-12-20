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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date
import studio.offline.wallpaper.domain.State as SourceState
import android.text.format.Formatter
import androidx.compose.ui.semantics.*

@Composable private fun sourceState(s:Source)=when(s.status) {
    SourceState.READY -> t("Ready","جاهز")
    SourceState.MISSING -> t("Reconnect required","يتطلب إعادة الربط")
    SourceState.SCANNING -> t("Scanning","جارٍ الفحص")
    SourceState.PARTIAL -> t("Incomplete","غير مكتمل")
    SourceState.BAD -> t("Unavailable","غير متاح")
    SourceState.TRANSIENT -> t("Temporary access. Keep an offline copy.","وصول مؤقت. احتفظ بنسخة محلية.")
}

@Composable fun SourcePage() {
    val ui=LocalUi.current
    val w=LocalWorld.current
    val current=w.album(LocalPlan.album) ?: return
    val jobs by ui.repo.scanJobs.collectAsStateWithLifecycle()
    var removal by remember { mutableStateOf<Source?>(null) }
    Column {
        TitleBar(t("Sources","المصادر"),ui::close){ TopAdd() }
        LazyColumn(Modifier.fillMaxWidth(),contentPadding=PaddingValues(start=18.dp,end=18.dp,bottom=32.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item {
                Label(current.label(),weight=FontWeight.Bold,size=20)
                Note(t("A linked folder follows new files. Selected files stay fixed. Choose a subfolder if Android blocks a storage root.",
                    "المجلد المرتبط يتابع الملفات الجديدة. الملفات المحددة تبقى ثابتة. اختر مجلدًا فرعيًا إذا منع أندرويد اختيار جذر التخزين."))
            }
            items(current.sourceIds,key={it}) { id->
                val s=w.source(id) ?: return@items
                val busy=s.id in jobs
                val files=w.files[id].orEmpty()
                val isFolder=s.kind==Origin.TREE
                fun update(next:Source,refresh:Boolean=false) {
                    ui.repo.task {
                        ui.repo.mutate { it.replace(next) }
                        ui.app.sources.observe(next)
                        if(refresh) ui.app.sources.refresh(next.id)
                    }
                }
                Panel {
                    val summary=sourceState(s)+" · "+if(files.size==1)t("1 item","عنصر واحد") else t("${files.size} items","${files.size} عناصر")
                    Toggle(if(id=="local-art") t("Built-in landscapes","المناظر المضمنة") else s.title,s.enabled,summary,enabled=!busy) {
                        update(s.copy(enabled=it),it)
                    }
                    if (s.refreshed>0) Note(t("Last refresh","آخر تحديث")+"  "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(s.refreshed)))
                    if (s.kind==Origin.COPY) Note(t("Offline copy","نسخة محلية")+" · "+Formatter.formatFileSize(ui.app,files.sumOf { it.size }))
                    if (isFolder && !busy) {
                        Toggle(t("Include subfolders","تضمين المجلدات الفرعية"),s.recursive,enabled=s.enabled) {update(s.copy(recursive=it),true)}
                        Toggle(t("Include hidden files","تضمين الملفات المخفية"),s.hidden,enabled=s.enabled) {update(s.copy(hidden=it),true)}
                        Choices(listOf(Policy.MIXED,Policy.IMAGES,Policy.VIDEOS),s.policy,{policyLabel(it)}) { update(s.copy(policy=it)) }
                        if(s.recursive && s.folders.isNotEmpty()) {
                            var show by remember { mutableStateOf(false) }
                            ItemRowUi(t("Exclude subfolders","استبعاد مجلدات فرعية"),s.blockedFolders.size.toString(),Glyph.FOLDER,{show=!show})
                            if(show) s.folders.forEach { (folder,label) ->
                                Toggle(label,folder in s.blockedFolders) {yes ->
                                    update(s.copy(blockedFolders=if(yes)s.blockedFolders+folder else s.blockedFolders-folder),true)
                                }
                            }
                        }
                    }
                    if (busy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick={ui.app.sources.cancel(id)}) { Text(t("Cancel scan","إلغاء الفحص")) }
                    } else {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            if(s.kind!=Origin.BUILT_IN) {
                                if(!s.needsPicker) TextButton(onClick={ui.app.sources.refresh(id,s.status==SourceState.PARTIAL)},enabled=s.enabled) {
                                    Text(if(s.status==SourceState.PARTIAL) t("Continue scan","متابعة الفحص") else t("Refresh","تحديث"))
                                }
                                if (s.kind!=Origin.COPY || s.status==SourceState.MISSING) TextButton(onClick={
                                    ui.addTo=current.id
                                    ui.browse(when(s.kind) {
                                        Origin.TREE -> Select.FOLDER
                                        Origin.COPY -> Select.COPY
                                        else -> Select.FILES
                                    },id)
                                }) {Text(t("Reconnect","إعادة ربط"))}
                            }
                            Spacer(Modifier.weight(1f))
                            if(id!="local-art" || current.id!="starter")
                                IconTap(Glyph.TRASH,t("Remove source","إزالة المصدر"),{removal=s},tint=Danger)
                        }
                        if(s.kind==Origin.FILE) TextButton(onClick={
                            ui.addTo=current.id
                            ui.browse(Select.COPY)
                        }) { Text(t("Keep an offline copy…","احتفظ بنسخة محلية…")) }
                    }
                }
            }
        }
    }
    removal?.let { s ->
        val last=s.kind==Origin.COPY && w.lib.albums.none { it.id!=current.id && s.id in it.sourceIds }
        Confirm(t("Remove source?","إزالة المصدر؟"),
            if(last) t("This deletes the last in-app copy. The original file is untouched.","سيتم حذف آخر نسخة داخل التطبيق دون تغيير الملف الأصلي.")
            else t("This only removes the link from this collection. Your original files stay in place.",
                "سيتم إلغاء ارتباط المصدر بهذه المجموعة فقط. تبقى الملفات الأصلية في مكانها."),
            t("Remove","إزالة"),{removal=null}) {
            ui.repo.task { ui.app.sources.detach(current.id,s.id,last) }
            removal=null
        }
    }
}

@Composable fun DetailsPage() {
    val ui=LocalUi.current
    val w=LocalWorld.current
    val a=w.album(LocalPlan.album) ?:return
    val m=w.resolve(a.id,true).firstOrNull { it.key==ui.inspectKey }
    val info by produceState<Info?>(null,m?.revision) { if(m!=null) value=ui.app.media.inspect(m) }
    Page(t("Media details","تفاصيل الوسائط"),ui::close) {
        if(m==null) { Note(t("This item is missing.","هذا العنصر مفقود."));return@Page }
        val fav=m.key in w.lib.favorites
        val excluded=m.key in a.excluded
        val providers=a.sourceIds.filter { id->w.files[id]?.any { it.key==m.key }==true }.mapNotNull(w::source)
        Picture(m,Modifier.fillMaxWidth().height(236.dp).clip(RoundedCornerShape(22.dp)),true,LocalPlan.edit(m.key))
        Row(verticalAlignment=Alignment.CenterVertically) {
            Label(m.label(),Modifier.weight(1f),size=21,weight=FontWeight.Bold)
            IconTap(Glyph.HEART,t("Favorite","المفضلة"),{ui.favorite(m.key)},Soft,Accent,fav)
        }
        Panel {
            Note(providers.joinToString(" · ") { it.title })
            Label(kindLabel(m)+(if(m.size>0)" · "+Formatter.formatFileSize(ui.app,m.size) else ""))
            info?.let { x ->
                if(m.art==null) Note("${x.width} × ${x.height}  ·  ${x.codec}")
                if(m.video) Note(shortTime((x.duration/1000).toInt())+" · "+
                    if(x.tracks==1)t("1 audio track","مسار صوتي واحد")
                    else if(x.tracks>0)t("${x.tracks} audio tracks","${x.tracks} مسارات صوتية") else t("No audio","بلا صوت"))
                Note(issueText(x.issue))
                Note(if(m.uri.startsWith("import:") || m.art!=null)t("Stored on device","محفوظ على الجهاز") else
                    t("Linked locally. Access depends on the file provider.","ملف مرتبط. يعتمد الوصول عليه على مزود الملفات."))
            }
            var tags by remember(m.key) { mutableStateOf(w.lib.tags[m.key].orEmpty()) }
            OutlinedTextField(tags,{tags=it.take(128)},label={Text(t("Tags","وسوم"))},modifier=Modifier.fillMaxWidth(),
                trailingIcon={IconTap(Glyph.TICK,t("Save tags","حفظ الوسوم"),{
                    ui.change { it.copy(tags=it.tags+(m.key to tags)) };ui.message="saved"
                })})
            Toggle(t("Exclude from collection","استبعاد من المجموعة"),excluded) {yes->
                ui.change { it.replace(a.copy(excluded=if(yes) a.excluded+m.key else a.excluded-m.key)) }
            }
            val ids=w.resolve(a.id,true).map { it.key }
            val order=(a.manualOrder.filter { it in ids } + ids).distinct()
            val i=order.indexOf(m.key)
            ItemRowUi(t("Manual order","ترتيب يدوي"),"${i+1} / ${ids.size}") {
                fun move(offset:Int) { val o=order.toMutableList();o.add(i+offset,o.removeAt(i))
                    ui.change { it.replace(a.copy(manualOrder=o)).copy(draft=it.draft.copy(sort=Sort.CUSTOM)) } }
                IconTap(Glyph.PREV,t("Move earlier","نقل للأمام"),{move(-1)},enabled=i>0)
                IconTap(Glyph.NEXT,t("Move later","نقل للخلف"),{move(1)},enabled=i>=0 && i<order.lastIndex)
            }
        }
        ActionButton(t("Edit wallpaper","تعديل الخلفية"),{
            ui.scope.launch {
                ui.repo.mutate { it.copy(draft=it.draft.copy(selected=m.key,mode=Mode.FIXED,asPoster=false,favoritesOnly=false)) }
                ui.go(Screen.EDIT)
            }
        },Modifier.fillMaxWidth(),Glyph.EDIT,enabled=!excluded && m.ok)
        ActionButton(t("Manage sources","إدارة المصادر"),{ui.go(Screen.SOURCES)},Modifier.fillMaxWidth(),Glyph.FOLDER,false)
    }
}

@Composable fun ColorPage() {
    val ui=LocalUi.current
    val colors=listOf(0xff173731,0xff3e9681,0xff97d4bd,0xffb5ced6,0xff375c94,0xff261f49,0xff744982,
        0xffdb829c,0xfff7c181,0xffdc6946,0xfffaf2dd,0xff090a0a).map { it.toInt() }
    var top by remember { mutableIntStateOf(colors[4]) }
    var bottom by remember { mutableIntStateOf(colors[2]) }
    var gradient by remember { mutableStateOf(true) }
    @Composable fun Picker(value:Int,set:(Int)->Unit) {
        colors.chunked(6).forEach { row ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                row.forEach { c->
                    Box(Modifier.sizeIn(maxWidth=48.dp,maxHeight=48.dp).weight(1f).aspectRatio(1f).padding(3.dp)
                        .clip(CircleShape).background(Color(c)).clickable { set(c) }.semantics {contentDescription="#%06X".format(c and 0xffffff)},
                        contentAlignment=Alignment.Center) {
                        if(value==c) Mark(Glyph.TICK,if(Color(c).luminance()>.4f)Ink else Paper,22)
                    }
                }
            }
        }
        var hex by remember(value) { mutableStateOf("%06X".format(value and 0xffffff)) }
        OutlinedTextField(hex,{hex=it.filter { c->c.isDigit() || c.lowercaseChar() in 'a'..'f' }.take(6)
            if(hex.length==6) set(hex.toInt(16) or 0xff000000.toInt())},singleLine=true,
            label={ Text(t("Hex color","رمز اللون")) },modifier=Modifier.fillMaxWidth())
    }
    Page(t("Create color","إنشاء لون"),ui::close) {
        Box(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(26.dp))
            .background(Brush.verticalGradient(listOf(Color(top),Color(if(gradient)bottom else top)))))
        Toggle(t("Two-color gradient","تدرج لونين"),gradient) { gradient=it }
        Panel { Picker(top){top=it} }
        if(gradient) Panel { Picker(bottom){bottom=it} }
        ActionButton(t("Use color","استخدم اللون"),{
            ui.scope.launch { ui.app.sources.addColor(ui.addTo,top,if(gradient)bottom else top);ui.switch(Tab.STUDIO) }
        },Modifier.fillMaxWidth(),Glyph.TICK)
    }
}
