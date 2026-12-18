package dev.alder;

import static org.robolectric.util.ReflectionHelpers.getField;

import android.graphics.Rect;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.List;

/**
 * Nothing in a scene is cut: no words end in "…", none are wider or taller than their view, a Skip Intro style button has room
 * for its label, and no view (nor a focus ring past its edge) reaches outside a parent that clips it. Run with
 * {@link Screen#textWiden} above 1 to stand in for a TV's wider glyphs.
 */
final class NoneCut {
    private NoneCut() {}

    /** What is cut under [root], which is also the outermost clip (the screen, or a card's window), added to [out]. */
    static void check(String scene, View root, List<String> out) {
        walk(scene, root, root, out);
    }

    private static void ok(List<String> out, String what, boolean fine) { if (!fine) out.add(what); }

    private static void walk(String scene, View root, View v, List<String> out) {
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() == 0f || v.getWidth() == 0 || v.getHeight() == 0) return;
        String what = scene + ": " + name(v);
        if (v instanceof TextView) text(what, (TextView) v, out);
        int ring = 0;
        if (v instanceof DrainButton) {
            float words = (Float) getField(v, "labelWidth") + (Float) getField(v, "detailWidth");
            float pad = getField(v, "padding");
            ok(out, what + ": room for its label (" + words + " + 2 x " + pad + " in " + v.getWidth() + ")", words + 2 * pad <= v.getWidth() + 1);
            // The white ring's outer half lies past the button's edge (1.5 dp of its 2 dp show inside).
            if ((Boolean) getField(v, "focusRing")) ring = (int) Math.ceil(v.getResources().getDisplayMetrics().density / 2);
        }
        Rect box = box(v);
        box.inset(-ring, -ring);
        // A parent that clips its children cuts each to the child's own bounds; one that clips to its padding, everything under it.
        View child = v;
        for (View p = parentOf(v); p != null; child = p, p = p == root ? null : parentOf(p)) {
            ViewGroup g = (ViewGroup) p;
            if (g.getClipChildren()) ok(out, what + " " + box.toShortString() + " cut by " + name(child) + " " + box(child).toShortString(), box(child).contains(box));
            Rect inner = box(g);
            inner.set(inner.left + g.getPaddingLeft(), inner.top + g.getPaddingTop(), inner.right - g.getPaddingRight(), inner.bottom - g.getPaddingBottom());
            boolean padded = g.getPaddingLeft() != 0 || g.getPaddingTop() != 0 || g.getPaddingRight() != 0 || g.getPaddingBottom() != 0;
            if (g.getClipToPadding() && padded) ok(out, what + " " + box.toShortString() + " cut by the padding of " + name(g) + " " + inner.toShortString(), inner.contains(box));
        }
        ok(out, what + " " + box.toShortString() + " off the window " + box(root).toShortString(), box(root).contains(box));
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) walk(scene, root, ((ViewGroup) v).getChildAt(i), out);
    }

    private static void text(String what, TextView t, List<String> out) {
        Layout l = t.getLayout();
        if (l == null || t.getText().length() == 0) return;
        int room = t.getWidth() - t.getCompoundPaddingLeft() - t.getCompoundPaddingRight();
        for (int i = 0; i < l.getLineCount(); i++) {
            ok(out, what + " \"" + t.getText() + "\": cut with …", l.getEllipsisCount(i) == 0);
            // Its ink, less the space a line breaks after.
            ok(out, what + " \"" + t.getText() + "\": line " + i + " " + l.getLineMax(i) + " px in " + room, l.getLineMax(i) <= room + 1);
        }
        if (t.getMaxLines() == 1) {
            float whole = Layout.getDesiredWidth(t.getText(), t.getPaint());
            ok(out, what + " \"" + t.getText() + "\": " + whole + " px on one line in " + room, whole <= room + 1);
        }
        int tall = t.getHeight() - t.getCompoundPaddingTop() - t.getCompoundPaddingBottom();
        ok(out, what + " \"" + t.getText() + "\": " + l.getHeight() + " px tall in " + tall, l.getHeight() <= tall + 1);
    }

    private static View parentOf(View v) { return v.getParent() instanceof View ? (View) v.getParent() : null; }

    private static Rect box(View v) {
        int[] at = new int[2];
        v.getLocationInWindow(at);
        // A mirrored view (the chat's shade at the right or the top, scale -1) reports its far corner: its box is the same.
        int x = v.getScaleX() < 0 ? at[0] - v.getWidth() : at[0], y = v.getScaleY() < 0 ? at[1] - v.getHeight() : at[1];
        return new Rect(x, y, x + v.getWidth(), y + v.getHeight());
    }

    private static String name(View v) {
        String id = v.getContentDescription() != null ? " \"" + v.getContentDescription() + "\""
            : v instanceof TextView ? " \"" + ((TextView) v).getText() + "\"" : "";
        return v.getClass().getSimpleName() + id;
    }
}
