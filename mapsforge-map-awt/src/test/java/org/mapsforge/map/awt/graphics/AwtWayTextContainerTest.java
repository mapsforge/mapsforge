/*
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Lesser General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License along with
 * this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.mapsforge.map.awt.graphics;

import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;
import org.mapsforge.core.graphics.Display;
import org.mapsforge.core.graphics.FontFamily;
import org.mapsforge.core.graphics.FontStyle;
import org.mapsforge.core.graphics.Style;
import org.mapsforge.core.graphics.TextOrientation;
import org.mapsforge.core.mapelements.WayTextContainer;
import org.mapsforge.core.model.LineSegment;
import org.mapsforge.core.model.LineString;
import org.mapsforge.core.model.Point;
import org.mapsforge.core.model.Rotation;

import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;

public class AwtWayTextContainerTest {
    private static final int WIDTH = 440;
    private static final int HEIGHT = 100;
    private static final int PATH_X = 28;
    private static final int PATH_Y = 60;

    @Test
    public void shapesPersianWayLabel() {
        assertWayLabelMatchesTextLayout("دادگستر", false);
    }

    @Test
    public void keepsArabicVowelMarksAttached() {
        assertWayLabelMatchesTextLayout("شَارِعُ الْجَامِعَةِ", false);
    }

    @Test
    public void ordersMixedHebrewAndLatinOnReversedWay() {
        assertWayLabelMatchesTextLayout("רחוב הרצל 12 (A4)", true);
    }

    @Test
    public void retainsLatinWayLabel() {
        assertWayLabelMatchesTextLayout("Mill Hill", false);
    }

    private static void assertWayLabelMatchesTextLayout(String text, boolean reverse) {
        BufferedImage actual = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        BufferedImage expected = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);

        AwtPaint fill = new AwtPaint();
        fill.setTypeface(FontFamily.SANS_SERIF, FontStyle.NORMAL);
        fill.setTextSize(38);
        Assume.assumeTrue("Test requires font coverage for " + text, fill.font.canDisplayUpTo(text) == -1);
        AwtPaint stroke = new AwtPaint(fill);
        stroke.setStyle(Style.STROKE);
        stroke.setStrokeWidth(3);

        Point start = new Point(PATH_X, PATH_Y);
        Point end = new Point(PATH_X + fill.getTextWidth(text), PATH_Y);
        LineString path = new LineString();
        path.segments.add(reverse ? new LineSegment(end, start) : new LineSegment(start, end));

        Graphics2D graphics = actual.createGraphics();
        AwtCanvas canvas = new AwtCanvas(graphics);
        canvas.setAntiAlias(false);
        WayTextContainer label = new WayTextContainer(AwtGraphicFactory.INSTANCE, path, Display.ALWAYS, 0,
                text, fill, stroke, fill.getTextHeight(text), TextOrientation.AUTO);
        label.draw(canvas, new Point(0, 0), null, Rotation.NULL_ROTATION);
        TextLayout layout = new TextLayout(text, fill.font, graphics.getFontRenderContext());
        graphics.dispose();

        Shape outline = layout.getOutline(AffineTransform.getTranslateInstance(PATH_X,
                PATH_Y + layout.getBounds().getHeight() / 4));
        Graphics2D reference = expected.createGraphics();
        reference.setColor(fill.color);
        reference.setStroke(stroke.stroke);
        reference.draw(outline);
        reference.fill(outline);
        reference.dispose();

        int covered = 0;
        int different = 0;
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                boolean expectedInk = expected.getRGB(x, y) != 0;
                boolean actualInk = actual.getRGB(x, y) != 0;
                if (expectedInk || actualInk) {
                    covered++;
                }
                if (expectedInk != actualInk) {
                    different++;
                }
            }
        }
        Assert.assertTrue("TextLayout must draw visible glyphs", covered > 0);
        // Rotating and translating each outline can round an edge differently from TextLayout.
        Assert.assertTrue("Different pixels for " + text + ": " + different + " of " + covered,
                different <= covered * 0.03);
    }
}
