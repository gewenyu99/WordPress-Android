package org.wordpress.android;

import androidx.annotation.NonNull;

import com.posthog.PostHog;
import com.posthog.android.PostHogAndroid;
import com.posthog.android.PostHogAndroidConfig;

import javax.inject.Inject;

import dagger.android.AndroidInjector;
import dagger.android.DispatchingAndroidInjector;
import dagger.android.HasAndroidInjector;

public class WordPressApp extends WordPress implements HasAndroidInjector {
    @Inject DispatchingAndroidInjector<Object> mDispatchingAndroidInjector;

    @Inject AppInitializer mAppInitializer;

    @Override
    public void onCreate() {
        super.onCreate();

        initializePostHog();
        mAppInitializer.init();
    }

    private void initializePostHog() {
        if (BuildConfig.POSTHOG_PROJECT_TOKEN == null || BuildConfig.POSTHOG_PROJECT_TOKEN.isEmpty()) {
            return;
        }

        PostHogAndroidConfig config = new PostHogAndroidConfig(
                BuildConfig.POSTHOG_PROJECT_TOKEN,
                BuildConfig.POSTHOG_HOST
        );
        config.setCaptureApplicationLifecycleEvents(true);
        config.setCaptureDeepLinks(true);
        config.setCaptureScreenViews(true);
        config.setSessionReplay(true);
        config.getErrorTrackingConfig().setAutoCapture(true);

        PostHogAndroid.setup(this, config);
        PostHog.register("app_name", BuildConfig.APPLICATION_ID);
    }

    @Override public AndroidInjector<Object> androidInjector() {
        return mDispatchingAndroidInjector;
    }

    @NonNull @Override public AppInitializer initializer() {
        return mAppInitializer;
    }
}
