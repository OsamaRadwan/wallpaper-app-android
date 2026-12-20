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
import android.app.TimePickerDialog
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import java.time.DayOfWeek

@Composable fun RotationPage() {
    val ui=LocalUi.current
    val w=LocalWorld.current
    val p=LocalPlan
    val album=w.album(p.album)
    val items=w.eligible(p)
    val target=items.find { it.key==p.selected } ?:items.firstOrNull()
    val renderer=p.route(target)
    val active=w.lib.applied.find { it.running && it.plan.target.includes(p.target) }
    var field by remember(p.intervalSec) { mutableStateOf(p.intervalSec.toString()) }
    Column {
        TitleBar(t("Rotation","التبديل")) {
            IconTap(Glyph.CLOCK,t("Profiles and schedules","الملفات والجداول"),{ui.go(Screen.PROFILES)},Soft,Accent)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start=20.dp,end=20.dp,bottom=32.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            if(active!=null && active.plan.mode!=Mode.FIXED) {
                Section(t("Active wallpaper","الخلفية الحالية"))
                PlaybackPanel(active)
                if(active.deck.pinUntil==null) TextButton(onClick={
                    val now=ZonedDateTime.now()
                    timeChoice(ui,now.hour*60+now.minute) { min->
                        var until=now.withHour(min/60).withMinute(min%60).withSecond(0).withNano(0)
                        if(!until.isAfter(now)) until=until.plusDays(1)
                        ui.step(active,Action.PIN,until.toInstant().toEpochMilli())
                    }
                }) {Text(t("Pin until a time…","تثبيت حتى وقت محدد…"))}
            }
            Panel {
                ItemRowUi(album?.label().orEmpty(),t("${items.size} available","${items.size} متاحة"),Glyph.LIBRARY,{ui.switch(Tab.LIBRARY)})
                Segments(Target.entries,p.target,{targetText(it)},::targetGlyph) { x->ui.draft {it.copy(target=x)} }
                Toggle(t("Automatic rotation","تبديل تلقائي"),p.mode.timed) { timed->
                    ui.draft { it.copy(mode=if(timed)Mode.SHUFFLE else Mode.FIXED,asPoster=false) }
                }
                if(p.mode.timed) {
                    Segments(listOf(Mode.SHUFFLE,Mode.ORDERED),p.mode,{modeLabel(it)}) { m->ui.draft {it.copy(mode=m)} }
                    if(p.mode==Mode.SHUFFLE) Note(t("Every item appears once before the next shuffle.",
                        "يظهر كل عنصر مرة واحدة قبل بدء دورة عشوائية جديدة."))
                } else Segments(listOf(Mode.FIXED,Mode.MANUAL),p.mode,{modeLabel(it)}) { mode-> ui.draft {it.copy(mode=mode,asPoster=false)} }
            }
            if(p.mode!=Mode.FIXED) Panel {
                Label(t("Allowed media","الوسائط المسموحة"),weight=FontWeight.Bold,size=17)
                Choices(Policy.entries,p.policy,{policyLabel(it)}) { policy->ui.draft {it.copy(policy=policy,asPoster=false)} }
                Toggle(t("Favorites only","المفضلة فقط"),p.favoritesOnly) { yes->ui.draft {it.copy(favoritesOnly=yes)} }
                if(p.mode!=Mode.SHUFFLE) {
                    Label(t("Sort items","ترتيب العناصر"))
                    Choices(Sort.entries,p.sort,{ when(it){
                        Sort.ADDED->t("Date added","تاريخ الإضافة")
                        Sort.NAME->t("Name","الاسم")
                        Sort.MODIFIED->t("Modified","تاريخ التعديل")
                        Sort.CUSTOM->t("Manual order","ترتيب يدوي")
                    } }) { sort->ui.draft {it.copy(sort=sort)} }
                }
            }
            if(p.mode.timed) Panel {
                Label(t("Change every","التغيير كل"),size=17,weight=FontWeight.Bold)
                Choices(listOf(30,60,300,900,1800,3600,10800,21600,43200,86400),p.intervalSec,{shortTime(it)}) { sec->
                    ui.draft {it.copy(intervalSec=sec)}
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(field,{field=it.filter(Char::isDigit).take(6)},Modifier.weight(1f),
                        label={Text(t("Custom seconds","المدة بالثواني"))},singleLine=true,
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                    IconTap(Glyph.TICK,t("Use interval","استخدام الفترة"),{
                        val n=field.toIntOrNull() ?: 0
                        if(n in 30..604800) ui.draft {it.copy(intervalSec=n)}
                    },Soft,Accent,enabled=(field.toIntOrNull() ?: 0) in 30..604800)
                }
                if ((field.toIntOrNull() ?:0) !in 30..604800) Note(t("Enter 30 to 604800 seconds.","أدخل من ٣٠ إلى ٦٠٤٨٠٠ ثانية."),color=Danger)
                if(renderer==Renderer.LIVE) {
                    Toggle(t("Count visible time only","احتساب مدة الظهور فقط"),p.visibleOnly,
                        t("Otherwise advance once when overdue on return.","وإلا يتم التبديل مرة واحدة عند العودة إذا انقضت الفترة.")) { yes->
                        ui.draft {it.copy(visibleOnly=yes)}
                    }
                    Toggle(t("Finish current clip","إكمال المقطع الحالي"),p.finishSegment,
                        t("Wait up to 30 extra seconds.","انتظار ٣٠ ثانية إضافية كحد أقصى.")) {yes->ui.draft {it.copy(finishSegment=yes)}}
                }
            }
            if(renderer==Renderer.LIVE) Panel {
                Toggle(t("Resume video position","متابعة الفيديو من آخر موضع"),p.resumePosition,
                    t("Otherwise restart at the segment start.","وإلا يبدأ المقطع من بدايته.")) {yes->ui.draft {it.copy(resumePosition=yes)}}
            }
            val intro=if(renderer==Renderer.LIVE)t("Live wallpaper","خلفية حية") else t("Native still","خلفية ثابتة للنظام")
            Label(intro,size=18,weight=FontWeight.Bold)
            Note(when {
                p.mode==Mode.FIXED -> t("The selection stays fixed until you change it.","يبقى الاختيار ثابتًا إلى أن تغيره.")
                renderer==Renderer.LIVE -> t("Short intervals and video collections use Android’s live wallpaper picker.",
                    "تستخدم الفترات القصيرة ومجموعات الفيديو منتقي الخلفيات الحية.")
                else -> t("Android schedules still changes approximately. Delays are possible in battery saver.",
                    "يجدول أندرويد تغييرات الصور بشكل تقريبي. قد يحدث تأخير في وضع توفير الطاقة.")
            })
            ActionButton(t("Set wallpaper","تعيين الخلفية"),{ui.ask(p.copy(selected=target?.key.orEmpty()))},Modifier.fillMaxWidth(),
                Glyph.TICK,enabled=target!=null)
            ItemRowUi(t("Profiles and schedules","الملفات والجداول"),t("Choose scenes by time and day","اختيار الخلفيات حسب الوقت واليوم"),Glyph.CLOCK,{ui.go(Screen.PROFILES)})
            ItemRowUi(t("History","السجل"),t("Review previous wallpapers","مراجعة الخلفيات السابقة"),Glyph.ROTATE,{ui.go(Screen.HISTORY)})
        }
    }
}

fun timeChoice(ui:Ui,initial:Int,done:(Int)->Unit) {
    val ctx=ui.activity ?:return
    TimePickerDialog(ctx,{_,h,m->done(h*60+m)},initial/60,initial%60,true).show()
}
fun clockText(minute:Int)="%02d:%02d".format(minute/60,minute%60)

@Composable fun TimeWindow(period:Period,change:(Period)->Unit) {
    val ui=LocalUi.current
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        ActionButton(clockText(period.start),{
            timeChoice(ui,period.start){change(period.copy(start=it))}
        },Modifier.weight(1f),Glyph.CLOCK,false)
        ActionButton(clockText(period.end),{
            timeChoice(ui,period.end){change(period.copy(end=it))}
        },Modifier.weight(1f),Glyph.CLOCK,false)
    }
    val locale=if(LocalArabic.current)Locale.forLanguageTag("ar") else Locale.ENGLISH
    LazyRow(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        items(7) { d->
            val day=d+1
            val name=DayOfWeek.of(day).getDisplayName(TextStyle.SHORT,locale)
            FilterChip(day in period.days,{change(period.copy(days=if(day in period.days)period.days-day else period.days+day))},
                label={Text(name)})
        }
    }
    if(period.start>=period.end) Note(t("Ends the following day. Weekdays refer to the start.","تنتهي في اليوم التالي. الأيام المحددة هي أيام البداية."))
}

@Composable fun ProfilePage() {
    val ui=LocalUi.current
    val w=LocalWorld.current
    val draft=LocalPlan
    var create by remember { mutableStateOf(false) }
    val win=winner(w.lib.profiles,ZonedDateTime.now())
    fun set(profile:Profile) {
        ui.repo.task {
            ui.repo.mutate { lib->lib.copy(profiles=lib.profiles.map { if(it.id==profile.id) profile else it }) }
            ui.app.control.schedule()
        }
    }
    Page(t("Profiles","ملفات الإعدادات"),ui::close) {
        Note(t("Save the current draft. Schedules can switch collections on the same screens using the same wallpaper type. Higher priority wins.",
            "احفظ المسودة الحالية. يمكن للجداول تبديل المجموعات على نفس الشاشات ونوع الخلفية. الأولوية الأعلى تفوز."))
        ActionButton(t("Save draft as profile","حفظ المسودة كملف"),{create=true},Modifier.fillMaxWidth(),Glyph.PLUS)
        w.lib.profiles.forEach { profile->key(profile.id) {
            Panel {
                val p=profile.plan
                ItemRowUi(profile.name,listOfNotNull(w.album(p.album)?.label(),targetText(p.target),modeLabel(p.mode)).joinToString(" · "),Glyph.STUDIO) {
                    IconTap(Glyph.TRASH,t("Delete profile","حذف الملف"),{
                        ui.repo.task {
                            ui.repo.mutate { l->l.copy(profiles=l.profiles.filterNot { it.id==profile.id },
                                applied=l.applied.map { a->if(a.profileId==profile.id) a.copy(profileId=null) else a }) }
                            ui.app.control.schedule()
                        }
                    },tint=Danger)
                }
                if(profile.id==win?.id) Label(t("Matches now","ينطبق الآن"),color=Accent)
                Toggle(t("Use a schedule","استخدام جدول"),profile.scheduleEnabled && profile.window!=null) {
                    set(profile.copy(window=profile.window ?: Period(),scheduleEnabled=it))
                }
                profile.window?.let { window->
                    TimeWindow(window){set(profile.copy(window=it))}
                    Label(t("Priority","الأولوية"))
                    Choices((0..5).toList(),profile.priority,{it.toString()}){set(profile.copy(priority=it))}
                }
                ActionButton(t("Open draft","فتح المسودة"),{ui.draft {p};ui.switch(Tab.STUDIO)},Modifier.fillMaxWidth(),primary=false)
            }
        } }
        w.lib.applied.filter { it.running }.forEach { a->
            Panel {
                Label(targetText(a.plan.target))
                Toggle(t("Override schedules","تجاوز الجداول"),a.overrideUntil!=null,
                    t("Keep this profile until released.","تثبيت ملف الإعدادات إلى حين إلغاء التجاوز.")) { yes->
                    ui.change { it.replace(a.copy(overrideUntil=if(yes)0 else null)) }
                }
                TextButton(onClick={
                    timeChoice(ui,720){min->
                        val now=ZonedDateTime.now()
                        var at=now.withHour(min/60).withMinute(min%60).withSecond(0)
                        if(!at.isAfter(now)) at=at.plusDays(1)
                        ui.change {it.replace(a.copy(overrideUntil=at.toInstant().toEpochMilli()))}
                    }
                }){Text(t("Override until…","تجاوز حتى…"))}
            }
        }
    }
    if(create) NameDialog(t("Profile name","اسم الملف"),"",{create=false}) { name->
        ui.change { lib->lib.copy(profiles=lib.profiles+Profile(name=name,plan=draft)) };create=false
    }
}

@Composable fun HistoryPage() {
    val ui=LocalUi.current
    val w=LocalWorld.current
    Column {
        TitleBar(t("History","السجل"),ui::close)
        LazyColumn(contentPadding=PaddingValues(start=20.dp,end=20.dp,bottom=32.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(w.lib.applied.isEmpty()) item {Note(t("Your applied wallpapers will appear here.","ستظهر الخلفيات التي عيّنتها هنا."))}
            if(w.lib.undo.isNotEmpty()) item {
                ActionButton(t("Preview previous setup","معاينة الإعداد السابق"),{ui.draft {w.lib.undo.last()};ui.switch(Tab.STUDIO)},
                    Modifier.fillMaxWidth(),Glyph.UNDO,false)
            }
            w.lib.applied.forEach { a->
                val plan=w.lib.effective(a)
                val lookup=w.resolve(plan.album,true).associateBy { it.key }
                item {Section(targetText(a.plan.target));if(a.running)PlaybackPanel(a)}
                items(a.deck.history.asReversed()) { key->
                    val m=lookup[key]
                    Row(Modifier.fillMaxWidth().clickable(enabled=m!=null) {
                        ui.draft { plan.copy(selected=key,mode=Mode.FIXED) };ui.switch(Tab.STUDIO)
                    },verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Picture(m,Modifier.size(48.dp,64.dp).clip(RoundedCornerShape(11.dp)))
                        Label(m?.label() ?: t("No longer available","لم يعد متاحًا"),Modifier.weight(1f))
                        if(m?.key==a.deck.current) Mark(Glyph.TICK,Accent)
                    }
                }
            }
        }
    }
}
