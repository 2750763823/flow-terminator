package cn.paperfly.mtdl;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

import java.util.Locale;

/**
 * 启动画面：「流量够么」渐变流光 logo + 呼吸光晕 + 进度线，约 1.5 秒后进入主界面。
 * 全部是本地动画，不加载图片资源，冷启动也很快。
 */
public class SplashActivity extends BaseActivity {

    private static final long HOLD_MS = 1500;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 用户在设置里关掉了启动画面：不画动画，直接进主界面
        if (!Prefs.splash()) {
            goNow();
            return;
        }
        setContentView(R.layout.activity_splash);

        final View ring = findViewById(R.id.ring);
        final TextView arrow = (TextView) findViewById(R.id.arrow);
        final TextView logo = (TextView) findViewById(R.id.logo);
        final TextView sub = (TextView) findViewById(R.id.sub);
        final View bar = findViewById(R.id.loadBar);

        // 1) 入场：圆环先缩放入场，文字轻微上浮
        ring.setAlpha(0f);
        ring.setScaleX(0.72f);
        ring.setScaleY(0.72f);
        ring.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(520).setInterpolator(new DecelerateInterpolator()).start();

        logo.setAlpha(0f);
        logo.setTranslationY(dp(14));
        logo.animate().alpha(1f).translationY(0f)
                .setStartDelay(160).setDuration(520)
                .setInterpolator(new DecelerateInterpolator()).start();

        sub.setAlpha(0f);
        sub.animate().alpha(1f).setStartDelay(320).setDuration(480).start();

        // 2) 光晕呼吸 + 箭头上下浮动
        ring.animate().setStartDelay(520).setDuration(1400)
                .setInterpolator(new LinearInterpolator())
                .withEndAction(() -> {}).start();
        ObjectAnimator pulse = ObjectAnimator.ofFloat(ring, "alpha", 1f, 0.62f, 1f);
        pulse.setDuration(2400);
        pulse.setStartDelay(520);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.start();

        ObjectAnimator bob = ObjectAnimator.ofFloat(arrow, "translationY", -3f, 4f, -3f);
        bob.setDuration(1600);
        bob.setRepeatCount(ValueAnimator.INFINITE);
        bob.setInterpolator(new LinearInterpolator());
        bob.start();

        // 3) 「流量够么」渐变流光：shader 横向平移，TileMode.REPEAT 做到无缝循环
        logo.post(() -> startShimmer(logo));

        // 4) 进度线
        bar.post(() -> {
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.42f);
            bar.animate().setDuration(1200).setInterpolator(new DecelerateInterpolator())
                    .setUpdateListener(a -> {
                        float f = (float) a.getAnimatedValue();
                        bar.getLayoutParams().width = Math.max(1, (int) (w * f));
                        bar.requestLayout();
                    }).start();
        });

        // 5) 倒计时 + 点击跳过
        final TextView skip = (TextView) findViewById(R.id.skip);
        skip.setOnClickListener(v -> goNow());
        new CountDownTimer(HOLD_MS, 100) {
            @Override
            public void onTick(long ms) {
                skip.setText(String.format(Locale.US, "跳过 %.1fs", ms / 1000f));
            }

            @Override
            public void onFinish() {
                skip.setText("跳过");
                goNow();
            }
        }.start();
    }

    /** 流光配色：主题强调色与正文色交替（随日夜主题变化）。 */
    private int[] gradColors() {
        int a = getColor(R.color.accent), f = getColor(R.color.fg);
        return new int[]{a, f, a, f, a};
    }

    /** 让文字表面跑一条渐变光带。 */
    private void startShimmer(TextView tv) {
        int w = tv.getWidth();
        if (w <= 0) return;
        final Paint paint = tv.getPaint();
        final LinearGradient g = new LinearGradient(0f, 0f, w, 0f, gradColors(), null, Shader.TileMode.REPEAT);
        paint.setShader(g);

        final Matrix m = new Matrix();
        ValueAnimator va = ValueAnimator.ofFloat(0f, w);
        va.setDuration(1800);
        va.setRepeatCount(ValueAnimator.INFINITE);
        va.setInterpolator(new LinearInterpolator());
        va.addUpdateListener(a -> {
            m.setTranslate((float) a.getAnimatedValue(), 0f);
            g.setLocalMatrix(m);
            tv.invalidate();
        });
        va.start();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private void goNow() {
        if (isFinishing()) return;
        startActivity(new Intent(this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    private void go() {
        if (isFinishing()) return;
        startActivity(new Intent(this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }
}
