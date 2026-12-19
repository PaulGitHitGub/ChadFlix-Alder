package dev.alder;

import android.app.Application;
import android.net.Uri;
import android.os.SystemClock;
import androidx.media3.common.C;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

/** One open copy takes every range from one address. Only the link's answers are fixtures. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class RoomRangesTest {
    private static final long SIZE = 9000;
    private final Uri link = Uri.parse("https://fixture.invalid/row");
    private final List<Uri> asked = new ArrayList<>();
    private final List<Long> from = new ArrayList<>();
    // What the row's link answers with next, and how a read on that answer ends.
    private Uri answer = Uri.parse("https://one.fixture.invalid/film");
    private long size = SIZE;
    private IOException openError, readError;

    private final RoomRanges ranges = new RoomRanges(link, () -> new DataSource() {
        private Uri at;
        private long next, readAt;
        @Override public long open(DataSpec spec) throws IOException {
            asked.add(spec.uri);
            from.add(spec.position);
            if (openError != null) throw openError;
            if (spec.position >= size) throw new IOException("416");
            at = spec.uri.equals(link) ? answer : spec.uri;
            next = spec.position;
            readAt = SystemClock.elapsedRealtime();
            return size - spec.position;
        }
        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            if (readError != null) throw readError;
            // Pass 8: an answer nobody read for over a minute went on with bytes from somewhere else.
            if (SystemClock.elapsedRealtime() - readAt > 60000) next += 4096;
            readAt = SystemClock.elapsedRealtime();
            int read = (int) Math.min(length, size - next);
            if (read <= 0) return C.RESULT_END_OF_INPUT;
            for (int i = 0; i < read; i++) buffer[offset + i] = (byte) (next++ % 251);
            return read;
        }
        @Override public Uri getUri() { return at; }
        @Override public void close() { at = null; }
        @Override public void addTransferListener(TransferListener listener) {}
    });

    private long open(long position) throws IOException {
        return ranges.createDataSource().open(new DataSpec.Builder().setUri(link).setPosition(position).build());
    }

    @Test public void everyLaterRangeGoesToTheAddressTheFirstOneCameFrom() throws IOException {
        assertEquals(SIZE, open(0));
        answer = Uri.parse("https://two.fixture.invalid/film");
        assertEquals(SIZE - 4000, open(4000));
        assertEquals(SIZE - 8000, open(8000));
        Uri first = Uri.parse("https://one.fixture.invalid/film");
        assertEquals(List.of(link, first, first), asked);
    }

    @Test public void anAddressThatStopsAnsweringIsLeftForTheLinkButACancelledReadKeepsIt() throws IOException {
        DataSource source = ranges.createDataSource();
        source.open(new DataSpec.Builder().setUri(link).build());
        readError = new InterruptedIOException(); // a seek cancels the read in flight
        assertThrows(IOException.class, () -> source.read(new byte[1], 0, 1));
        open(4000);
        assertEquals(Uri.parse("https://one.fixture.invalid/film"), asked.get(1));
        readError = new IOException(new SocketTimeoutException());
        assertThrows(IOException.class, () -> source.read(new byte[1], 0, 1));
        readError = null;
        answer = Uri.parse("https://two.fixture.invalid/film");
        open(4000);
        assertEquals(link, asked.get(2));
        // The new address is kept in turn. One that refuses the next range is dropped as well.
        openError = new IOException("403");
        assertThrows(IOException.class, () -> open(6000));
        assertEquals(answer, asked.get(3));
        openError = null;
        open(6000);
        assertEquals(link, asked.get(4));
    }

    @Test public void anAnswerOfAnotherSizeIsRefusedInsteadOfParsedAsTheSameFilm() throws IOException {
        open(0);
        readError = new IOException("reset");
        DataSource source = ranges.createDataSource();
        source.open(new DataSpec.Builder().setUri(link).setPosition(100).build());
        assertThrows(IOException.class, () -> source.read(new byte[1], 0, 1));
        readError = null;
        size = 700; // the link now hands out a placeholder clip
        assertThrows(IOException.class, () -> open(200));
        size = SIZE;
        assertEquals(SIZE - 200, open(200));
    }

    // Pass 8: all five file errors came 23 to 50 s after playing on from a pause or lobby wait of
    // 70 s or more, from the answer that had been open through it. Nine pauses of 4 to 7 s gave none.
    @Test public void anAnswerLeftUnreadThroughALongPauseIsAskedForAgainFromTheNextByte() throws IOException {
        DataSource source = ranges.createDataSource();
        source.open(new DataSpec.Builder().setUri(link).setPosition(1000).build());
        byte[] film = new byte[300];
        source.read(film, 0, 100);
        SystemClock.sleep(7000);
        source.read(film, 100, 100);
        assertEquals(List.of(1000L), from);
        SystemClock.sleep(100000);
        source.read(film, 200, 100);
        for (int i = 0; i < film.length; i++) assertEquals((byte) ((1000 + i) % 251), film[i]);
        assertEquals(List.of(link, Uri.parse("https://one.fixture.invalid/film")), asked);
        assertEquals(List.of(1000L, 1200L), from);
    }

    // The film's last range is read to its end and then sits open: there is no byte after it to ask for.
    @Test public void anAnswerReadToTheEndOfTheFilmIsNotAskedForAgain() throws IOException {
        DataSource source = ranges.createDataSource();
        source.open(new DataSpec.Builder().setUri(link).setPosition(SIZE - 100).build());
        byte[] film = new byte[200];
        assertEquals(100, source.read(film, 0, 200));
        SystemClock.sleep(100000);
        assertEquals(C.RESULT_END_OF_INPUT, source.read(film, 100, 100));
        assertEquals(List.of(SIZE - 100), from);
    }

    @Test public void requestsForAnythingButTheRowsLinkAreLeftAlone() throws IOException {
        open(0);
        Uri other = Uri.parse("https://fixture.invalid/other");
        size = 12;
        assertEquals(12, ranges.createDataSource().open(new DataSpec.Builder().setUri(other).build()));
        assertEquals(List.of(link, other), asked);
    }
}
