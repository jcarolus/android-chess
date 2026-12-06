package jwtc.android.chess.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import java.util.Locale;
import jwtc.android.chess.R;
import jwtc.android.chess.constants.ColorSchemes;
import jwtc.chess.Pos;
import jwtc.chess.board.BoardConstants;

public class ChessSquareView extends View {
    private int pos;
    private boolean selected;
    private boolean highlighted;
    private boolean focussed;
    private boolean move;
    private boolean belowPiece;
    private boolean drawBoardBackground = true;

    private static Paint paint = new Paint();
    private static Paint highlightPaint = new Paint();
    private static final String TAG = "ChessSquareView";

    public ChessSquareView(Context context, int pos) {
        super(context);
        this.setFocusable(false);
        this.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);

        this.pos = pos;
        selected = false;
        highlighted = false;
        focussed = false;
        move = false;
        belowPiece = false;
    }

    public int getPos() {
        return pos;
    }

    public void setPos(int pos) {
        if (this.pos != pos) {
            this.pos = pos;
            this.invalidate();
        }
    }

    public void setSelected(boolean selected) {
        if (this.selected != selected) {
            this.selected = selected;
            this.invalidate();
        }
    }

    public boolean getSelected() {
        return this.selected;
    }

    public void setHighlighted(boolean highlighted) {
        if (this.highlighted != highlighted) {
            this.highlighted = highlighted;
            this.invalidate();
        }
    }

    public boolean getHighlighted() {
        return this.highlighted;
    }

    public void setFocussed(boolean focussed) {
        if (this.focussed != focussed) {
            this.focussed = focussed;
            this.invalidate();
        }
    }

    public void setMove(boolean move) {
        if (this.move != move) {
            this.move = move;
            this.invalidate();
        }
    }

    public void setBelowPiece(boolean belowPiece) {
        if (this.belowPiece != belowPiece) {
            this.belowPiece = belowPiece;
            this.invalidate();
        }
    }

    public void setDrawBoardBackground(boolean drawBoardBackground) {
        if (this.drawBoardBackground != drawBoardBackground) {
            this.drawBoardBackground = drawBoardBackground;
            invalidate();
        }
    }

    public void onDraw(Canvas canvas) {
        final int fieldColor = Pos.getFieldColor(pos);

        if (drawBoardBackground) {
            if (this.selected) {
                paint.setColor(ColorSchemes.getSelectedColor());
            } else {
                paint.setColor(
                        fieldColor == BoardConstants.WHITE
                                ? ColorSchemes.getLight()
                                : ColorSchemes.getDark());
            }
            canvas.drawRect(new Rect(0, 0, getWidth(), getHeight()), paint);

            int patternDrawable = ColorSchemes.getSelectedPatternDrawable();
            if (patternDrawable > 0) {
                if (fieldColor == BoardConstants.BLACK
                                && patternDrawable == R.drawable.diagonal_stripes
                        || patternDrawable != R.drawable.diagonal_stripes) {
                    Drawable d = getResources().getDrawable(patternDrawable, null);
                    d.setTint(
                            patternDrawable == R.drawable.diagonal_stripes
                                    ? ColorSchemes.getLight()
                                    : ColorSchemes.getSelectedColor());
                    d.setBounds(0, 0, getWidth(), getHeight());
                    d.draw(canvas);
                }
            }
        }

        if (focussed) {
            Drawable d = getResources().getDrawable(R.drawable.ic_select, null);
            d.setBounds(0, 0, getWidth(), getHeight());
            d.draw(canvas);
        }

        if (drawBoardBackground && ColorSchemes.showCoords) {
            String coord = "";
            if (pos > 55) {
                coord = Pos.colToString(pos).toUpperCase(Locale.getDefault());
            } else {
                if (pos % 8 == 0) {
                    coord = Pos.rowToString(pos);
                }
            }
            if (coord.length() > 0) {
                final boolean isRot = ColorSchemes.isRotated;
                final int size = getHeight();
                final int textSize = size > 60 ? ((int) (size) / 5) : 10;

                paint.setFlags(Paint.ANTI_ALIAS_FLAG);
                paint.setColor(ColorSchemes.getCoordBackgroundColor());
                canvas.drawRect(
                        isRot ? size - textSize : 0,
                        isRot ? 0 : size - textSize,
                        isRot ? size : textSize,
                        isRot ? textSize : size,
                        paint);

                paint.setColor(ColorSchemes.getCoordTextColor());
                paint.setTextSize(textSize - 4);
                canvas.drawText(
                        coord,
                        isRot ? size - textSize + 4 : 4,
                        isRot ? textSize - 4 : size - 4,
                        paint);
            }
        }

        if (highlighted) {
            highlightPaint.setStyle(Paint.Style.FILL);
            highlightPaint.setColor(ColorSchemes.getHightlightColor());
            canvas.drawRect(new Rect(0, 0, getWidth(), getHeight()), highlightPaint);
        }

        if (move) {
            int strokeWidth = getWidth() / 16;
            highlightPaint.setStyle(Paint.Style.FILL);
            highlightPaint.setStrokeWidth(belowPiece ? strokeWidth : 0);
            highlightPaint.setColor(
                    fieldColor == BoardConstants.WHITE
                            ? ColorSchemes.getDark()
                            : ColorSchemes.getLight());
            canvas.drawCircle(
                    getWidth() / 2,
                    getHeight() / 2,
                    belowPiece ? getHeight() / 2 - strokeWidth : getHeight() / 8,
                    highlightPaint);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}
