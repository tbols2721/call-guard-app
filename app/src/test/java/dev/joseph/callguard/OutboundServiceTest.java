package dev.joseph.callguard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.IBinder;
import android.os.Looper;
import android.telecom.CallRedirectionService;
import android.telecom.PhoneAccountHandle;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Observe the reply that the real service gives Android's call-redirection adapter. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE)
public class OutboundServiceTest {
    private static final String BLOCKED = "+12025550102";
    private static final String INBOUND_ONLY = "+12025550104";
    private static final String UNLISTED = "+12025550108";
    private final List<String> replies = new ArrayList<>();
    private OutboundBlockService service;
    private Object adapter;
    private Class<?> adapterType;

    @Before
    public void setUp() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        BlockStore store = new BlockStore(context);
        store.add("Outgoing", BLOCKED, "US", true, false, false);
        store.add("Incoming", INBOUND_ONLY, "US", false, true, false);
        service = Robolectric.buildService(OutboundBlockService.class).create().get();
        // The adapter is an internal Android binder interface. Keep it in test code.
        adapterType = Class.forName("com.android.internal.telecom.ICallRedirectionAdapter");
        adapter = Proxy.newProxyInstance(adapterType.getClassLoader(), new Class<?>[] {adapterType},
                (proxy, method, args) -> {
                    replies.add(method.getName());
                    return null;
                });
    }

    private void expectReply(String expected) {
        assertEquals(Collections.singletonList(expected), replies);
        replies.clear();
    }

    private static Uri tel(String number) {
        return Uri.fromParts("tel", number, null);
    }

    private void dispatchThroughApi35Binder(String dialed) throws Exception {
        IBinder binder = service.onBind(new Intent(CallRedirectionService.SERVICE_INTERFACE));
        String descriptor = binder.getInterfaceDescriptor();
        Class.forName(descriptor)
                .getMethod("placeCall", adapterType, Uri.class, PhoneAccountHandle.class, boolean.class)
                .invoke(binder.queryLocalInterface(descriptor), adapter, tel(dialed), null, false);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void android15BinderCancelsBlockedDestinationsAndPlacesAllowedCalls() throws Exception {
        for (String dialed : new String[] {BLOCKED, "2025550102,9", "*672025550102"}) {
            dispatchThroughApi35Binder(dialed);
            expectReply("cancelCall");
        }
        for (String dialed : new String[] {UNLISTED, INBOUND_ONLY}) {
            dispatchThroughApi35Binder(dialed);
            expectReply("placeCallUnmodified");
        }
    }

    @Test
    public void fourArgumentCallbackUsesCanonicalDestinationForBothDecisions() {
        // API 35's framework lacks the API 37 Binder entry. Invoke the app's overload directly.
        ReflectionHelpers.setField(service, "mCallRedirectionAdapter", adapter);
        service.onPlaceCall(tel(BLOCKED), tel("2025550102;123"), null, true);
        expectReply("cancelCall");
        service.onPlaceCall(tel(UNLISTED), tel("2025550108;2025550102"), null, false);
        expectReply("placeCallUnmodified");
        service.onPlaceCall(tel(INBOUND_ONLY), tel("2025550104"), null, true);
        expectReply("placeCallUnmodified");
    }

    @Test
    public void internationalMissStillNormalizesNationalTrunkAndExtraNanpPrefix() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        new BlockStore(context).add("UK", "+442079460018", "GB", true, true, false);
        dispatchThroughApi35Binder("+4402079460018");
        expectReply("cancelCall");
        dispatchThroughApi35Binder("+112025550102");
        expectReply("cancelCall");
        assertTrue(new BlockStore(context).blocksCarrierCall(
                "+4402079460018", "US", BlockStore.Direction.INBOUND));
    }

    @Test
    public void missingOrStaleValidationMarkerRechecksLegacyRows() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        android.content.SharedPreferences prefs =
                context.getSharedPreferences("call_guard_private", Context.MODE_PRIVATE);
        String marker = "validated_rules_v4_phone_8_13_55";
        String old = "{\"version\":1,\"entries\":[{\"label\":\"Old\",\"region\":\"US\","
                + "\"e164\":\"" + BLOCKED + "\"}]}";
        assertTrue(prefs.edit().clear().putString("rules_json", old).commit());
        dispatchThroughApi35Binder(BLOCKED);
        expectReply("cancelCall");
        assertEquals(old, prefs.getString(marker, null));
        assertTrue(prefs.edit().putInt(marker, 17).commit());
        dispatchThroughApi35Binder(UNLISTED);
        expectReply("placeCallUnmodified");
        assertEquals(old, prefs.getString(marker, null));

        // A structurally valid JSON record with a bad number also invalidates the cache.
        assertTrue(prefs.edit().putString("rules_json", old.replace(BLOCKED, "+10000000000"))
                .commit());
        dispatchThroughApi35Binder(UNLISTED);
        expectReply("cancelCall");
        assertEquals(old, prefs.getString(marker, null));
    }

    @Test
    public void canonicalAliasRespectsRebootAndDelayExpiry() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        android.provider.Settings.Global.putInt(context.getContentResolver(),
                android.provider.Settings.Global.BOOT_COUNT, 4);
        String alias = "+12025550106";
        BlockStore store = new BlockStore(context);
        BlockStore.Entry delayed = new BlockStore.Entry("Group",
                java.util.Arrays.asList("+12025550105", alias), "US",
                true, false, false, false, false, 30);
        store.add(delayed);
        assertTrue(store.change(delayed, null));
        dispatchThroughApi35Binder(alias);
        expectReply("cancelCall");
        android.provider.Settings.Global.putInt(context.getContentResolver(),
                android.provider.Settings.Global.BOOT_COUNT, 5);
        dispatchThroughApi35Binder(alias);
        expectReply("cancelCall");
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(31));
        dispatchThroughApi35Binder(alias);
        expectReply("placeCallUnmodified");
    }

    @Test
    public void damagedRuleStoreCancelsEligibleCallsThroughEitherCallback() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertTrue(context.getSharedPreferences("call_guard_private", Context.MODE_PRIVATE)
                .edit().putString("rules_json", "{").commit());
        dispatchThroughApi35Binder(UNLISTED);
        expectReply("cancelCall");
        service.onPlaceCall(tel(UNLISTED), tel("2025550108"), null, false);
        expectReply("cancelCall");
        assertEquals("Rules were unavailable. The outgoing call was canceled.",
                new BlockStore(context).getLastError());
    }
}
