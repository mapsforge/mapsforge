/*
 * Copyright 2019 Adrian Batzill
 * Copyright 2019 devemux86
 *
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
/*
Copyright 2006 Jerry Huxtable

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

   http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
*/
package org.mapsforge.map.awt.graphics;

import java.awt.Font;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.geom.FlatteningPathIterator;
import java.awt.geom.GeneralPath;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.text.Bidi;

/**
 * See http://www.jhlabs.com/java/java2d/strokes/
 */
public class TextStroke implements Stroke {
    private String text;
    private Font font;
    private FontRenderContext frc;
    private boolean stretchToFit = false;
    private boolean repeat = false;
    private AffineTransform t = new AffineTransform();

    private static final float FLATNESS = 1;

    public TextStroke(String text, Font font, FontRenderContext frc) {
        this(text, font, frc, true, false);
    }

    public TextStroke(String text, Font font, FontRenderContext frc, boolean stretchToFit, boolean repeat) {
        this.text = text;
        this.font = font;
        this.frc = frc;
        this.stretchToFit = stretchToFit;
        this.repeat = repeat;
    }

    public Shape createStrokedShape(Shape shape) {
        GlyphVector glyphVector = layoutGlyphVector();
        GeneralPath result = new GeneralPath();
        int glyphCount = glyphVector.getNumGlyphs();
        if (glyphCount == 0) {
            return result;
        }

        float textWidth = (float) glyphVector.getGlyphPosition(glyphCount).getX();
        if (textWidth <= 0 && (stretchToFit || repeat)) {
            return result;
        }
        float factor = stretchToFit ? measurePathLength(shape) / textWidth : 1;
        if (factor <= 0) {
            return result;
        }

        // Way text container was made larger by text height.
        double baselineOffset = glyphVector.getVisualBounds().getHeight() / 4;
        PathIterator it = new FlatteningPathIterator(shape.getPathIterator(null), FLATNESS);
        float[] points = new float[6];
        float moveX = 0, moveY = 0;
        float lastX = 0, lastY = 0;
        float next = 0;
        int currentGlyph = 0;
        float firstCenter = glyphCenter(glyphVector, 0, textWidth);
        float center = firstCenter;
        while (currentGlyph < glyphCount && !it.isDone()) {
            switch (it.currentSegment(points)) {
                case PathIterator.SEG_MOVETO:
                    moveX = lastX = points[0];
                    moveY = lastY = points[1];
                    result.moveTo(moveX, moveY);
                    next = currentGlyph == 0 ? firstCenter
                            : glyphVector.getGlyphMetrics(currentGlyph).getAdvanceX() * 0.5f;
                    break;

                case PathIterator.SEG_CLOSE:
                    points[0] = moveX;
                    points[1] = moveY;
                    // Fall into....

                case PathIterator.SEG_LINETO:
                    float thisX = points[0];
                    float thisY = points[1];
                    float dx = thisX - lastX;
                    float dy = thisY - lastY;
                    float distance = (float) Math.sqrt(dx * dx + dy * dy);
                    if (distance > 0 && distance >= next) {
                        float r = 1.0f / distance;
                        float angle = (float) Math.atan2(dy, dx);
                        while (currentGlyph < glyphCount && distance >= next) {
                            Shape glyph = glyphVector.getGlyphOutline(currentGlyph);
                            float x = lastX + next * dx * r;
                            float y = lastY + next * dy * r;
                            t.setToTranslation(x, y);
                            t.rotate(angle);
                            t.translate(-center, baselineOffset);
                            result.append(t.createTransformedShape(glyph), false);
                            currentGlyph++;
                            if (currentGlyph < glyphCount) {
                                // Combining marks can sit to the left of their base glyph's center.
                                float nextCenter = Math.max(center, glyphCenter(glyphVector, currentGlyph, textWidth));
                                next += (nextCenter - center) * factor;
                                center = nextCenter;
                            } else if (repeat) {
                                currentGlyph = 0;
                                next += (textWidth - center + firstCenter) * factor;
                                center = firstCenter;
                            }
                        }
                    }
                    next -= distance;
                    lastX = thisX;
                    lastY = thisY;
                    break;
            }
            it.next();
        }

        return result;
    }

    private static float glyphCenter(GlyphVector glyphs, int index, float textWidth) {
        float position = (float) glyphs.getGlyphPosition(index).getX();
        float advance = glyphs.getGlyphMetrics(index).getAdvanceX();
        return Math.max(0, Math.min(textWidth, position + advance / 2));
    }

    private GlyphVector layoutGlyphVector() {
        char[] characters = text.toCharArray();
        if (!Bidi.requiresBidi(characters, 0, characters.length)) {
            return font.createGlyphVector(frc, text);
        }

        Bidi bidi = new Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT);
        int runCount = bidi.getRunCount();
        GlyphVector[] runs = new GlyphVector[runCount];
        byte[] levels = new byte[runCount];
        int glyphCount = 0;
        for (int i = 0; i < runCount; i++) {
            levels[i] = (byte) bidi.getRunLevel(i);
            int direction = (levels[i] & 1) == 0 ? Font.LAYOUT_LEFT_TO_RIGHT : Font.LAYOUT_RIGHT_TO_LEFT;
            runs[i] = font.layoutGlyphVector(frc, characters, bidi.getRunStart(i), bidi.getRunLimit(i), direction);
            glyphCount += runs[i].getNumGlyphs();
        }
        if (runCount == 1) {
            return runs[0];
        }
        Bidi.reorderVisually(levels, 0, runs, 0, runCount);

        int[] glyphCodes = new int[glyphCount];
        int index = 0;
        for (GlyphVector run : runs) {
            int count = run.getNumGlyphs();
            System.arraycopy(run.getGlyphCodes(0, count, null), 0, glyphCodes, index, count);
            index += count;
        }

        // Lay out the already-shaped glyphs in visual order, including their mark offsets.
        GlyphVector visual = font.createGlyphVector(frc, glyphCodes);
        index = 0;
        double advance = 0;
        for (GlyphVector run : runs) {
            int count = run.getNumGlyphs();
            for (int i = 0; i < count; i++) {
                Point2D position = run.getGlyphPosition(i);
                position.setLocation(advance + position.getX(), position.getY());
                visual.setGlyphPosition(index++, position);
            }
            advance += run.getGlyphPosition(count).getX();
        }
        visual.setGlyphPosition(glyphCount, new Point2D.Double(advance, 0));
        return visual;
    }

    public float measurePathLength(Shape shape) {
        PathIterator it = new FlatteningPathIterator(shape.getPathIterator(null), FLATNESS);
        float points[] = new float[6];
        float moveX = 0, moveY = 0;
        float lastX = 0, lastY = 0;
        float thisX = 0, thisY = 0;
        int type = 0;
        float total = 0;

        while (!it.isDone()) {
            type = it.currentSegment(points);
            switch (type) {
                case PathIterator.SEG_MOVETO:
                    moveX = lastX = points[0];
                    moveY = lastY = points[1];
                    break;

                case PathIterator.SEG_CLOSE:
                    points[0] = moveX;
                    points[1] = moveY;
                    // Fall into....

                case PathIterator.SEG_LINETO:
                    thisX = points[0];
                    thisY = points[1];
                    float dx = thisX - lastX;
                    float dy = thisY - lastY;
                    total += (float) Math.sqrt(dx * dx + dy * dy);
                    lastX = thisX;
                    lastY = thisY;
                    break;
            }
            it.next();
        }

        return total;
    }

}
