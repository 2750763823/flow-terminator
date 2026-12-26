package cn.paperfly.mtdl;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;

/** 所有界面的基类：按“外观”设置覆盖日夜模式。 */
public abstract class BaseActivity extends Activity {

    private int appliedMode = 0;

    @Override
    protected void attachBaseContext(Context base) {
        int mode = Prefs.themeOf(base);
        appliedMode = mode;
        if (mode == 1 || mode == 2) {
            Configuration c = new Configuration(base.getResources().getConfiguration());
            int night = mode == 2 ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
            c.uiMode = (c.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
            base = base.createConfigurationContext(c);
        }
        super.attachBaseContext(base);
    }

    @Override
    protected void onResume() {
        super.onResume();
        int want = Prefs.themeOf(this);
        if (want != appliedMode) {
            recreate();
            return;
        }
        if (want == 0) {
            int sys = getApplicationContext().getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            int cur = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            if (sys != cur) recreate();
        }
    }
}
