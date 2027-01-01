package top.saymzx.floatnavball;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.HorizontalScrollView;

/** v204：scrollX 由 MacroActivity 驱动，HSV 不自己滚。
 *  v211：水平跟手切页的检测搬到这里（原来在外层 SwipeScrollView）：
 *  水平位移超阈值且占主导时拦截整串手势，实时回调 dx；松手回调 up=true 由页面决定切不切。
 *  垂直方向不拦截——交给两页各自的 ScrollView 独立滚动，宏/组合不再共用垂直滚动量。
 *  阈值口径与旧版一致：8dp + 主导比 1.1，判定成立锚点重置防起步跳变。 */
public class PagerScrollView extends HorizontalScrollView {

    /** dx=水平位移（负=左滑）；up=true 表示松手/取消。 */
    public interface OnSwipeListener { void onSwipe(float dx, boolean up); }

    private float sx, sy;
    private boolean horizontal;
    public OnSwipeListener swipeListener;

    public PagerScrollView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
    }

    private boolean trackDown(MotionEvent e) {
        sx = e.getX();
        sy = e.getY();
        horizontal = false;
        return true;
    }

    private boolean trackMove(MotionEvent e) {
        float dx = e.getX() - sx, dy = e.getY() - sy;
        if (!horizontal && Math.abs(dx) > dp(8) && Math.abs(dx) > Math.abs(dy) * 1.1f) {
            horizontal = true;
            sx = e.getX();
            sy = e.getY();
        }
        return horizontal;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                trackDown(e);
                break;
            case MotionEvent.ACTION_MOVE:
                if (trackMove(e)) {
                    if (swipeListener != null) swipeListener.onSwipe(e.getX() - sx, false);
                    return true; // 拦截整串手势，不再传给页内 ScrollView
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                horizontal = false;
                break;
        }
        return false; // 垂直手势放行给子 View
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                trackDown(e);
                break;
            case MotionEvent.ACTION_MOVE:
                if (trackMove(e)) {
                    if (swipeListener != null) swipeListener.onSwipe(e.getX() - sx, false);
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                float dx = e.getX() - sx;
                boolean was = horizontal;
                horizontal = false;
                if (was && swipeListener != null) swipeListener.onSwipe(dx, true);
                break;
            }
        }
        if (horizontal) return true;
        return false; // HSV 不自己滚
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}