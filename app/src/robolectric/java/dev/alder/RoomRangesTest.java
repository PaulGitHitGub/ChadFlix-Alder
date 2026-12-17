package dev.alder;

import android.app.Application;
import android.net.Uri;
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
    // What the row's link answers with next, and how a read on that answer ends.
    private Uri answer = Uri.parse("https://one.fixture.invalid/film");
    private long size = SIZE;
    private IOException openError, readError;

    private final RoomRanges ranges = new RoomRanges(link, () -> new DataSource() {
        private Uri at;
        @Override public long open(DataSpec spec) throws IOException {
            asked.add(spec.uri);
            if (openError != null) throw openError;
            at = spec.uri.equals(link) ? answer : spec.uri;
            return size - spec.position;
        }
        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            if (readError != null) throw readError;
            return length;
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

    @Test public void requestsForAnythingButTheRowsLinkAreLeftAlone() throws IOException {
        open(0);
        Uri other = Uri.parse("https://fixture.invalid/other");
        size = 12;
        assertEquals(12, ranges.createDataSource().open(new DataSpec.Builder().setUri(other).build()));
        assertEquals(List.of(link, other), asked);
    }
}
