package jwtc.android.chess.views;

import android.content.Context;
import android.text.Layout;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import java.util.IdentityHashMap;
import java.util.Map;

/** Keeps toggle labels readable by stacking choices when a horizontal row does not fit. */
public class WrappingButtonToggleGroup extends MaterialButtonToggleGroup {
    private final Map<View, LinearLayout.LayoutParams> horizontalParams = new IdentityHashMap<>();
    private final Map<View, int[]> horizontalInsets = new IdentityHashMap<>();
    private int preferredOrientation = -1;
    private boolean stacked;

    public WrappingButtonToggleGroup(Context context) {
        super(context);
    }

    public WrappingButtonToggleGroup(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public WrappingButtonToggleGroup(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public void addView(View child, int index, ViewGroup.LayoutParams params) {
        super.addView(child, index, params);
        if (child instanceof MaterialButton) {
            MaterialButton button = (MaterialButton) child;
            // The parent sets maxLines and ellipsize when it adds each button.
            button.setMaxLines(Integer.MAX_VALUE);
            button.setEllipsize(null);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (preferredOrientation == -1) {
            preferredOrientation = getOrientation();
        }
        if (preferredOrientation == HORIZONTAL) {
            int requiredWidth = getPaddingLeft() + getPaddingRight();
            float totalWeight = 0;
            float widthPerWeight = 0;
            for (int i = 0; i < getChildCount(); i++) {
                MaterialButton button = (MaterialButton) getChildAt(i);
                if (button.getVisibility() == GONE) {
                    continue;
                }
                CharSequence label = button.getText();
                if (button.getTransformationMethod() != null) {
                    label = button.getTransformationMethod().getTransformation(label, button);
                }
                LinearLayout.LayoutParams params =
                        stacked
                                ? horizontalParams.get(button)
                                : (LinearLayout.LayoutParams) button.getLayoutParams();
                int labelWidth =
                        (int) Math.ceil(Layout.getDesiredWidth(label, button.getPaint()))
                                + button.getCompoundPaddingLeft()
                                + button.getCompoundPaddingRight();
                int buttonWidth = Math.max(button.getMinWidth(), labelWidth);
                requiredWidth += params.leftMargin + params.rightMargin;
                if (params.width == 0 && params.weight > 0) {
                    totalWeight += params.weight;
                    widthPerWeight = Math.max(widthPerWeight, buttonWidth / params.weight);
                } else {
                    requiredWidth += buttonWidth;
                }
            }
            requiredWidth += (int) Math.ceil(widthPerWeight * totalWeight);
            boolean shouldStack =
                    MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
                            && requiredWidth > MeasureSpec.getSize(widthMeasureSpec);
            if (shouldStack != stacked) {
                setOrientation(shouldStack ? VERTICAL : HORIZONTAL);
                for (int i = 0; i < getChildCount(); i++) {
                    MaterialButton child = (MaterialButton) getChildAt(i);
                    if (shouldStack) {
                        LinearLayout.LayoutParams params =
                                (LinearLayout.LayoutParams) child.getLayoutParams();
                        horizontalParams.put(child, new LinearLayout.LayoutParams(params));
                        LinearLayout.LayoutParams vertical = new LinearLayout.LayoutParams(params);
                        vertical.width = LayoutParams.MATCH_PARENT;
                        vertical.height = LayoutParams.WRAP_CONTENT;
                        vertical.weight = 0;
                        child.setLayoutParams(vertical);
                        // The vertical insets would show as gaps between stacked buttons.
                        horizontalInsets.put(
                                child, new int[] {child.getInsetTop(), child.getInsetBottom()});
                        child.setInsetTop(0);
                        child.setInsetBottom(0);
                    } else {
                        child.setLayoutParams(horizontalParams.remove(child));
                        int[] insets = horizontalInsets.remove(child);
                        child.setInsetTop(insets[0]);
                        child.setInsetBottom(insets[1]);
                    }
                }
                stacked = shouldStack;
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
