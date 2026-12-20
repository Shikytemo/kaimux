package com.termux.app.home;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/**
 * Music settings: only Monochrome and SoundCloud exist as sources, and each
 * has its own on/off switch that survives a restart.
 */
@RunWith(RobolectricTestRunner.class)
public class MusicProvidersTest {

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        MusicProviders.setMonochromeEnabled(context, true);
        MusicProviders.setSoundCloudEnabled(context, true);
    }

    @Test
    public void bothSourcesAreOnByDefault() {
        MusicProviders.prefs(context).edit()
            .remove("provider_monochrome_enabled")
            .remove("provider_soundcloud_enabled")
            .apply();
        assertTrue(MusicProviders.isMonochromeEnabled(context));
        assertTrue(MusicProviders.isSoundCloudEnabled(context));
        assertTrue(MusicProviders.anySourceEnabled(context));
    }

    @Test
    public void togglesAreIndependentAndPersist() {
        MusicProviders.setSoundCloudEnabled(context, false);
        assertTrue(MusicProviders.isMonochromeEnabled(context));
        assertFalse(MusicProviders.isSoundCloudEnabled(context));
        assertTrue(MusicProviders.anySourceEnabled(context));

        MusicProviders.setMonochromeEnabled(context, false);
        assertFalse(MusicProviders.anySourceEnabled(context));

        MusicProviders.setSoundCloudEnabled(context, true);
        assertFalse(MusicProviders.isMonochromeEnabled(context));
        assertTrue(MusicProviders.isSoundCloudEnabled(context));
        assertTrue(MusicProviders.anySourceEnabled(context));
    }

    @Test
    public void genericSourceApiOnlyKnowsTheTwoSources() {
        assertTrue(MusicProviders.isSourceEnabled(context, MusicProviders.MONOCHROME));
        assertTrue(MusicProviders.isSourceEnabled(context, MusicProviders.SOUNDCLOUD));
        assertFalse(MusicProviders.isSourceEnabled(context, MusicProviders.LOCAL));
        assertFalse(MusicProviders.isSourceEnabled(context, MusicProviders.NAVIDROME));
        assertFalse(MusicProviders.isSourceEnabled(context, MusicProviders.JIOSAAVN));
        assertFalse(MusicProviders.isSourceEnabled(context, MusicProviders.AUDIUS));
        assertFalse(MusicProviders.isSourceEnabled(context, MusicProviders.OPENVERSE));
        assertFalse(MusicProviders.isSourceEnabled(context, MusicProviders.RADIO));
        assertFalse(MusicProviders.isSourceEnabled(context, null));

        MusicProviders.setSourceEnabled(context, MusicProviders.SOUNDCLOUD, false);
        assertFalse(MusicProviders.isSoundCloudEnabled(context));
        // unknown ids must never touch the stored switches
        MusicProviders.setSourceEnabled(context, MusicProviders.LOCAL, true);
        MusicProviders.setSourceEnabled(context, null, true);
        assertTrue(MusicProviders.isMonochromeEnabled(context));
        assertFalse(MusicProviders.isSoundCloudEnabled(context));
    }
}
