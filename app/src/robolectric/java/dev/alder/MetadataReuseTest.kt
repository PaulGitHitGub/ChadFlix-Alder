package dev.alder
import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[29], application=Application::class)
class MetadataReuseTest {
    @Test fun reuseAfterRemoval() {
        val c=RuntimeEnvironment.getApplication()
        val prefs=c.getSharedPreferences("settings",0)
        check(Profiles.add(c,"First","fixture1").id=="1")
        check(Profiles.add(c,"Second","fixture2").id=="2")
        Profiles.setActive(c,"1")
        val lists=Watchlists(prefs,"watchlists@1")
        val activity=Robolectric.buildActivity(MainActivity::class.java).get()
        val read=MainActivity::class.java.getDeclaredMethod("lbxSeen",String::class.java).apply { isAccessible=true }
        val write=MainActivity::class.java.getDeclaredMethod("saveLbxSeen",String::class.java,List::class.java).apply { isAccessible=true }
        val id="lbx:fixture"
        fun seen()=read.invoke(activity,id)
        val pages=listOf("Lists:Movies","Lists:Shows","Lists:My Lists")
        val keys=pages.flatMap { listOf("rowsOn:$it","rowOrder:$it","rowsOn:combined:$it","rowOrder:combined:$it") }
        for (suffix in listOf("1","2","11")) {
            for (key in keys) prefs.edit().putString("$key@$suffix",if(key.startsWith("rowsOn")) """{"liked:episodes":true}""" else """["liked:episodes"]""").apply()
            prefs.edit().putLong("likedPartsAt@$suffix",111L).putString("lbxSeen:$id@$suffix","""["old"]""").apply()
            if (suffix!="1") prefs.edit().putLong("showing:MyLists:likedPartsAt@$suffix",222L).putString("showing:MyLists:lbxSeen:$id@$suffix","""["neighbor"]""").apply()
        }
        check(lists.likedAt()==0L && seen()==null)
        val initial=prefs.all.toMap()
        check(lists.toggleLike(WatchTitle("s:1","series","Fixture",null,null,part=SavedPart("s",1))))
        write.invoke(activity,id,listOf(Meta(JSONObject("""{"id":"one","type":"movie","name":"Fixture"}"""))))
        check(lists.likedAt()>111L && seen()==setOf("one"))
        initial.forEach { (k,v)->check(prefs.all[k]==v) { k } }
        Profiles.remove(c,"1")
        check(Profiles.all(c).map { it.id }==listOf("2"))
        check(Profiles.add(c,"Replacement","fixture3").id=="1")
        check(Profiles.active(c)?.name=="Replacement")
        check(lists.likedAt()==0L && lists.likes().isEmpty() && seen()==null)
        check(keys.none { prefs.contains("$it@1") })
        for (page in pages) check(HomeStyle.rowOrder(c,page).isEmpty() && HomeStyle.rowsOn(c,page).length()==0)
        initial.filterKeys { !it.endsWith("@1") }.forEach { (k,v)->check(prefs.all[k]==v) { k } }
        Profiles.setActive(c,"2")
        check(Watchlists(prefs,"watchlists@2").likedAt()==222L && seen()==setOf("neighbor"))
    }
}
