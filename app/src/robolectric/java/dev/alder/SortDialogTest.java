package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.widget.ImageView;
import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import android.widget.TextView;
import java.net.ServerSocket;
import java.net.Socket;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.io.File;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SortDialogTest {
    ServerSocket server;
    final List<String> paths = new CopyOnWriteArrayList<>();
    volatile int status = 200;
    volatile String failKey = "";
    volatile String metas = "[]";
    volatile CountDownLatch respond = new CountDownLatch(0);
    final CountDownLatch art = new CountDownLatch(1);
    volatile byte[] picture;
    LetterboxdListActivity activity;
    ActivityController<LetterboxdListActivity> controller;
    Dialog dialog;
    @Before public void fixture() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        server = new ServerSocket();
        server.bind(new InetSocketAddress("127.0.0.1",0));
        new Thread(() -> {
            while (!server.isClosed()) try(Socket socket = server.accept()) {
                socket.setSoTimeout(3000);
                BufferedReader reader=new BufferedReader(new InputStreamReader(socket.getInputStream()));
                String path = URI.create(reader.readLine().split(" ")[1]).getPath();
                while (!reader.readLine().isEmpty()) {}
                paths.add(path);
                if (path.startsWith("/art/")) {
                    if (path.startsWith("/art/new")) art.await(5, TimeUnit.SECONDS);
                    byte[] data = path.endsWith("broken") ? new byte[0] : picture;
                    socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: "+data.length+"\r\nConnection: close\r\n\r\n").getBytes());
                    socket.getOutputStream().write(data);
                    continue;
                }
                respond.await(5, TimeUnit.SECONDS);
                String body = "{\"metas\":"+metas+"}";
                int code=!failKey.isEmpty() && path.contains(failKey) ? 500 : status;
                socket.getOutputStream().write(("HTTP/1.1 "+code+" Fixture\r\nContent-Length: "+body.length()+"\r\nConnection: close\r\n\r\n"+body).getBytes());
            } catch(Exception e) { if(!server.isClosed()) throw new AssertionError(e); }
        }).start();
    }
    @After public void close() throws Exception {
        respond.countDown();
        art.countDown();
        if (dialog != null) dialog.dismiss();
        if (controller != null) controller.pause().stop().destroy();
        server.close();
    }
    void await(BooleanSupplier condition) throws Exception {
        long until = System.nanoTime()+8_000_000_000L;
        do {
            shadowOf(Looper.getMainLooper()).idle();
            if (condition.getAsBoolean()) return;
            Thread.sleep(10);
        } while (System.nanoTime()<until);
        fail("timeout "+paths+" focus "+activity.getCurrentFocus()+" finishing "+activity.isFinishing());
    }
    void launch(String id,String language,int scale) throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("account",0).edit().putString("authKey","fixture").commit();
        app.getSharedPreferences("settings",0).edit().putString("appLanguage",language).putInt("uiScale",scale).commit();
        String url = "http://127.0.0.1:"+server.getLocalPort()+"/manifest.json";
        JSONArray sorts = new JSONArray(List.of("Shortest","Longest","Film Name","Popularity","Average Rating (High)",
            "Average Rating (Low)","Release Date (Newest)","Release Date (Oldest)","Recently Added","Oldest Added"));
        if (id.equals("letterboxd-recommended")) sorts = new JSONArray(List.of("Film Name"));
        JSONObject catalog = new JSONObject().put("type","movie").put("id",id).put("genres",sorts);
        JSONObject manifest = new JSONObject().put("id","community.stremboxd").put("catalogs",new JSONArray().put(catalog));
        JSONObject addon = new JSONObject().put("transportUrl",url).put("manifest",manifest);
        Http.INSTANCE.setSaved(new File(app.getCacheDir(),"answers"));
        Http.INSTANCE.keep("https://api.strem.io/api/addonCollectionGet",
            new JSONObject().put("type","AddonCollectionGet").put("authKey","fixture").put("update",true).toString(),
            new JSONObject().put("result",new JSONObject().put("addons",new JSONArray().put(addon))).toString());
        assertNotNull(Stremio.INSTANCE.savedAddons("fixture"));
        Intent intent = new Intent(app,LetterboxdListActivity.class).putExtra("addon",url).putExtra("catalog",id)
            .putExtra("type","movie").putExtra("name","Fixture");
        controller = Robolectric.buildActivity(LetterboxdListActivity.class,intent).setup();
        activity = controller.get();
        await(() -> !paths.isEmpty() && activity.getResults().getChildCount()>0);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(40));
        System.out.println("activity touch="+activity.getHeroButton().isInTouchMode()+" focus="+activity.getWindow().getDecorView().findFocus());
    }
    ViewGroup open() {
        activity.getHeroButton().requestFocus();
        activity.getHeroButton().performClick();
        shadowOf(Looper.getMainLooper()).idle();
        dialog = activity.getLastChoose();
        assertTrue(dialog.isShowing());
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(40));
        System.out.println("dialog touch="+dialog.getWindow().getDecorView().isInTouchMode()+" focus="+dialog.getCurrentFocus());
        ViewGroup rows = (ViewGroup)dialog.getCurrentFocus().getParent();
        System.out.println("menu "+rows.getWidth()+"x"+rows.getHeight()+" at x="+dialog.getWindow().getAttributes().x+" row="+rows.getChildAt(1).getHeight());
        return rows;
    }
    void capture(ViewGroup rows,String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(rows.getHeight()>0 && rows.getHeight()<=864);
        assertTrue(rows.getWidth()>0 && rows.getWidth()+dialog.getWindow().getAttributes().x<=1920);
        for(int i=1;i<rows.getChildCount();i++) {
            TextView row = (TextView)rows.getChildAt(i);
            assertEquals(row.getText().toString(),1,row.getLineCount());
            assertEquals(0,row.getLayout().getEllipsisCount(0));
        }
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap bitmap = Bitmap.createBitmap(rows.getWidth(),rows.getHeight(),Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(0xff16120f);
        rows.draw(canvas);
        try(FileOutputStream out=new FileOutputStream(new File(dir,name+".png"))){
            bitmap.compress(Bitmap.CompressFormat.PNG,100,out);
        }
    }
    void large(String language) throws Exception {
        launch("letterboxd-watchlist",language,115);
        ViewGroup rows = open();
        rows.getChildAt(3).requestFocus();
        capture(rows,"large-"+language);
    }
    @Test public void english() throws Exception { large("en"); }
    void press(int code) {
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,code));
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,code));
        shadowOf(Looper.getMainLooper()).idle();
    }
    Bitmap bitmap(MediaCardView card) {
        ImageView image = getField(card,"image");
        if (!image.isShown() || !card.getPictureShown() || image.getAlpha() == 0f || image.getDrawable() == null) return null;
        return ((BitmapDrawable)image.getDrawable()).getBitmap();
    }
    @Test public void coldSortKeepsDrawnArtUntilDecoded() throws Exception {
        var png = new ByteArrayOutputStream();
        Bitmap sample = Bitmap.createBitmap(24,36,Bitmap.Config.ARGB_8888);
        sample.eraseColor(0xff976324);
        sample.compress(Bitmap.CompressFormat.PNG,100,png);
        picture = png.toByteArray();
        String base = "http://127.0.0.1:"+server.getLocalPort()+"/art/";
        metas = "[{\"id\":\"one\",\"name\":\"First\",\"poster\":\""+base+"oldP\",\"background\":\""+base+"oldH\"},"
            +"{\"id\":\"two\",\"name\":\"Fallback\",\"poster\":\""+base+"oldP\"},{\"id\":\"three\"},{\"id\":\"four\"}]";
        launch("letterboxd-top250","en",100);
        MediaCardView hero = getField(activity,"picture");
        ViewGroup grid = activity.getResults();
        ViewGroup row = (ViewGroup)grid.getChildAt(0);
        MediaCardView first = (MediaCardView)row.getChildAt(0);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(310));
        await(() -> hero.getHasBackdrop() && first.getPictureShown() && ((MediaCardView)row.getChildAt(1)).getPictureShown());
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300));
        Bitmap oldHero = bitmap(hero), oldPoster = bitmap(first);
        assertNotNull(oldHero);
        assertNotNull(oldPoster);
        metas = metas.replaceFirst("oldP","newP").replace("oldP","new-broken").replace("oldH","newH")
            .replace("First","Second").replace("\"one\"","\"next\"");
        assertTrue(open().getChildAt(2).requestFocus());
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        await(() -> !row.isAttachedToWindow());
        MediaCardView next = (MediaCardView)((ViewGroup)grid.getChildAt(0)).getChildAt(0);
        MediaCardView broken = (MediaCardView)((ViewGroup)grid.getChildAt(0)).getChildAt(1);
        assertEquals("Second",activity.getBand().getText().toString());
        assertSame(oldPoster,bitmap(next));
        assertSame(oldPoster,bitmap(broken));
        assertSame(oldHero,bitmap(hero));
        assertFalse(hero.getHasBackdrop());
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        assertSame(oldHero,bitmap(hero));
        art.countDown();
        await(() -> hero.getHasBackdrop() && bitmap(next) != oldPoster && bitmap(broken) == null);
        assertTrue(broken.getPictureShown());
        assertNotNull(bitmap(next));
        assertNotNull(bitmap(hero));
        assertNotSame(oldHero,bitmap(hero));
    }
    @Test public void sortKeepsPostersAndHeroUntilReplacement() throws Exception {
        metas="[{\"id\":\"one\",\"name\":\"First\"},{\"id\":\"two\"},{\"id\":\"three\"},{\"id\":\"four\"}]";
        launch("letterboxd-top250","en",100);
        ViewGroup grid = activity.getResults();
        View first = ((ViewGroup)grid.getChildAt(0)).getChildAt(0);
        assertTrue(open().getChildAt(2).requestFocus());
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        respond = new CountDownLatch(1);
        metas="[{\"id\":\"four\",\"name\":\"Longest\"},{\"id\":\"three\"},{\"id\":\"two\"},{\"id\":\"one\"}]";
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        await(() -> paths.size()==2);
        assertTrue(paths.get(1).endsWith("genre=Longest.json"));
        assertTrue(first.isShown());
        assertEquals("First",activity.getBand().getText().toString());
        activity.getHeroButton().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(activity.getHeroButton().hasFocus());
        respond.countDown();
        await(() -> !first.isAttachedToWindow());
        assertEquals("Longest",activity.getBand().getText().toString());
        assertTrue(activity.getHeroButton().hasFocus());
        activity.getHeroButton().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN));
        assertSame(((ViewGroup)grid.getChildAt(0)).getChildAt(0),grid.findFocus());
        assertEquals("four",((Meta)grid.findFocus().getTag()).getId());
        assertTrue(open().getChildAt(1).requestFocus());
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        await(() -> "First".contentEquals(activity.getBand().getText()));
        assertTrue(activity.getHeroButton().hasFocus());
        assertEquals(2,paths.size()); // List Order came from the saved page
    }
    @Test public void failedSortReleasesOldGridAndAllowsRetry() throws Exception {
        metas="[{\"id\":\"one\",\"name\":\"First\"},{\"id\":\"two\"},{\"id\":\"three\"},{\"id\":\"four\"}]";
        launch("letterboxd-top250","en",100);
        View original = activity.getResults().getChildAt(0);
        assertTrue(open().getChildAt(2).requestFocus());
        status=503;
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        await(() -> !original.isAttachedToWindow());
        assertEquals("",activity.getBand().getText().toString());
        activity.getHeroButton().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN));
        View retry = activity.getResults().findFocus();
        assertEquals("Try Again",((TextView)retry).getText().toString());
        status=200;
        retry.performClick();
        await(() -> "First".contentEquals(activity.getBand().getText()));
        assertTrue(activity.getHeroButton().hasFocus());
    }
    @Test public void previewBackApplyAndReopen() throws Exception {
        metas="[{\"id\":\"one\"},{\"id\":\"two\"},{\"id\":\"three\"},{\"id\":\"four\"}]";
        launch("letterboxd-watchlist","en",100);
        View original = activity.getResults().getChildAt(0);
        ViewGroup rows = open();
        assertEquals(8,rows.getChildCount());
        assertSame(rows.getChildAt(1),dialog.getCurrentFocus());
        TextView release = (TextView)rows.getChildAt(4);
        assertEquals("Release Date",release.getText().toString());
        assertTrue(release.requestFocus());
        capture(rows,"normal-en");
        int width = release.getWidth();
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        capture(rows,"normal-flipped");
        assertEquals(width,release.getWidth());
        assertTrue(rows.getChildAt(1).isSelected());
        assertEquals(1,paths.size());
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(dialog.isShowing());
        assertEquals(1,paths.size());
        rows = open();
        release = (TextView)rows.getChildAt(4);
        release.requestFocus();
        press(KeyEvent.KEYCODE_DPAD_LEFT);
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(dialog.isShowing());
        await(() -> paths.size()==2 && !original.isAttachedToWindow());
        assertTrue(paths.toString(),paths.get(1).endsWith("genre=Release Date (Oldest).json"));
        assertEquals("Oldest Release",activity.getSortButton().getValue().getText().toString());
        assertEquals(View.GONE,activity.getSortButton().getKey().getVisibility());
        rows = open();
        release = (TextView)rows.getChildAt(4);
        assertSame(release,dialog.getCurrentFocus());
        assertTrue(release.isSelected());
        capture(rows,"normal-applied");
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertFalse(release.isSelected());
        rows.getChildAt(2).requestFocus();
        assertTrue(release.isSelected());
        release.requestFocus();
        assertTrue(release.isSelected());
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(2,paths.size());
        System.out.println(paths);
    }
    @Test public void smallList() throws Exception {
        metas="[{\"id\":\"one\"},{\"id\":\"two\"},{\"id\":\"three\"}]";
        launch("letterboxd-top250","en",100);
        assertEquals(View.GONE,activity.getHeroButton().getVisibility());
        assertTrue(activity.getWindow().getDecorView().findFocus() instanceof MediaCardView);
    }
    @Test public void weeklyWithPosters() throws Exception {
        metas="[{\"id\":\"one\"},{\"id\":\"two\"},{\"id\":\"three\"},{\"id\":\"four\"}]";
        launch("letterboxd-popular--not-watched","en",100);
        assertEquals(View.GONE,activity.getHeroButton().getVisibility());
        assertTrue(activity.getWindow().getDecorView().findFocus() instanceof MediaCardView);
    }
    @Test public void closedButtonWords() throws Exception {
        launch("letterboxd-watched","en",100);
        int[] labels = {R.string.lbx_list_order,R.string.lbx_sort_shortest,R.string.lbx_sort_longest,
            R.string.lbx_highest_rated,R.string.lbx_lowest_rated,R.string.lbx_newest_release,R.string.lbx_oldest_release,
            R.string.list_sort_name,R.string.lbx_sort_popular,R.string.list_sort_recent,R.string.lbx_sort_oldest,
            R.string.lbx_recently_watched,R.string.lbx_first_watched};
        String[] names = {"List Order","Shortest","Longest","Highest Rated","Lowest Rated","Newest Release","Oldest Release",
            "A–Z","Popularity","Recently Added","Oldest Added","Recently Watched","First Watched"};
        for(int i=0;i<labels.length;i++){
            activity.fitSort(activity.getString(labels[i]));
            assertEquals(names[i],activity.getSortButton().getValue().getText().toString());
            boolean prefix=activity.getSortButton().getKey().getVisibility()==View.VISIBLE;
            if(i==0||i==1||i==2||i==7) assertTrue(names[i],prefix);
            System.out.println("Pill "+(prefix ? "Sort " : "")+names[i]);
        }
        ViewGroup rows = open();
        assertEquals("Date Watched",((TextView)rows.getChildAt(7)).getText().toString());
    }
    @Test public void weeklyFailureRetryEmpty() throws Exception {
        status=503;
        launch("letterboxd-popular--not-watched","en",100);
        assertEquals(View.GONE, activity.getHeroButton().getVisibility());
        View retry=activity.getWindow().getDecorView().findFocus();
        assertEquals("Try Again",((TextView)retry).getText().toString());
        status=200;
        retry.performClick();
        await(() -> paths.size()==2 && activity.getResults().getChildCount()>0);
        assertEquals(View.GONE, activity.getHeroButton().getVisibility());
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(40));
        assertSame(activity.getResults().getChildAt(0),activity.getWindow().getDecorView().findFocus());
        System.out.println(paths);
    }
    @Test public void losingOnlySortFocusesFirstPoster() throws Exception {
        metas="[{\"id\":\"one\"},{\"id\":\"two\"},{\"id\":\"three\"},{\"id\":\"four\"}]";
        failKey="genre=Film Name";
        launch("letterboxd-recommended","en",100);
        ViewGroup rows = open();
        assertEquals(3, rows.getChildCount());
        rows.getChildAt(2).requestFocus();
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        await(() -> paths.size()>=3 && activity.getHeroButton().getVisibility()==View.GONE);
        assertEquals(View.GONE,activity.getHeroButton().getVisibility());
        assertEquals(paths.get(0),paths.get(2));
        await(() -> activity.getWindow().getDecorView().findFocus() instanceof MediaCardView);
        assertEquals("one", ((Meta)activity.getWindow().getDecorView().findFocus().getTag()).getId());
    }
    @Test public void fallbackAndPaging() throws Exception {
        metas="[{\"id\":\"one\"},{\"id\":\"two\"},{\"id\":\"three\"},{\"id\":\"four\"}]";
        failKey="genre=Shortest";
        launch("letterboxd-top250","en",100);
        View original = activity.getResults().getChildAt(0);
        ViewGroup rows = open();
        assertEquals(7,rows.getChildCount());
        rows.getChildAt(2).requestFocus();
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        await(() -> paths.size()>=3 && !original.isAttachedToWindow());
        assertEquals("List Order",activity.getSortButton().getValue().getText().toString());
        assertTrue(paths.toString(), paths.get(1).endsWith("genre=Shortest.json"));
        assertEquals(paths.get(0),paths.get(2));
        rows = open();
        rows.getChildAt(2).requestFocus();
        capture(rows,"single-direction");
        View restored = activity.getResults().getChildAt(0);
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        await(() -> paths.size()>=4 && !restored.isAttachedToWindow());
        activity.page$app(new ExploreQuery(),100);
        assertEquals(5,paths.size());
        assertTrue(paths.toString(),paths.get(3).endsWith("genre=Longest.json"));
        assertTrue(paths.toString(),paths.get(4).endsWith("genre=Longest&skip=100.json"));
        System.out.println(paths);
    }
}
