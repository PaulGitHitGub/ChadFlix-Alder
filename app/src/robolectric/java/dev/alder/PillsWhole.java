package dev.alder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;

/** Every room pill shows its full label on one line: none broken ("End for" without "Everyone"), none cut with "…". */
final class PillsWhole {
    private PillsWhole() {}

    static int check(View root) {
        if (root.getVisibility() != View.VISIBLE) return 0;
        if (root instanceof RoomPill) {
            RoomPill pill = (RoomPill) root;
            Layout layout = pill.getLayout();
            String label = pill.getText().toString();
            assertEquals(label + ": one line", 1, layout.getLineCount());
            assertEquals(label + ": not cut", 0, layout.getEllipsisCount(0));
            float words = pill.getPaint().measureText(label);
            assertTrue(label + ": room for every letter", words <= pill.getWidth() - pill.getCompoundPaddingLeft() - pill.getCompoundPaddingRight() + 1); // an icon's room too
            return 1;
        }
        int pills = 0;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) pills += check(((ViewGroup) root).getChildAt(i));
        return pills;
    }
}
