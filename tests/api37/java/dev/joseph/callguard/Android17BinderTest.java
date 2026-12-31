package dev.joseph.callguard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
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

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, manifest = Config.NONE)
public class Android17BinderTest {
    private static final String BLOCKED = "+12025550102";
    private static final String INBOUND_ONLY = "+12025550104";
    private static final String UNLISTED = "+12025550108";
    private final List<String> replies = new ArrayList<>();
    private Object adapter;
    private Object binderInterface;
    private Method placeCall;

    @Before
    public void bindAndroid17Service() throws Exception {
        assertEquals(37, Build.VERSION.SDK_INT);
        Context context = RuntimeEnvironment.getApplication();
        BlockStore store = new BlockStore(context);
        store.add("Outgoing", BLOCKED, "US", true, false, false);
        store.add("Incoming", INBOUND_ONLY, "US", false, true, false);
        OutboundBlockService service =
                Robolectric.buildService(OutboundBlockService.class).create().get();
        IBinder binder = service.onBind(new Intent(CallRedirectionService.SERVICE_INTERFACE));
        String descriptor = binder.getInterfaceDescriptor();
        binderInterface = binder.queryLocalInterface(descriptor);

        // These internal Android interfaces are available on the framework under test.
        Class<?> adapterType = Class.forName("com.android.internal.telecom.ICallRedirectionAdapter");
        placeCall = Class.forName(descriptor).getMethod(
                "placeCall", adapterType, Uri.class, Uri.class, PhoneAccountHandle.class, boolean.class);
        adapter = Proxy.newProxyInstance(adapterType.getClassLoader(), new Class<?>[] {adapterType},
                (proxy, method, args) -> {
                    replies.add(method.getName());
                    return null;
                });
    }

    private void checkCall(String canonical, String original, String expectedReply) throws Exception {
        replies.clear();
        placeCall.invoke(binderInterface, adapter, Uri.fromParts("tel", canonical, null),
                Uri.fromParts("tel", original, null), null, false);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(Collections.singletonList(expectedReply), replies);
    }

    @Test
    public void android17DispatchesCanonicalAndOriginalNumbers() throws Exception {
        checkCall(BLOCKED, "2025550102;123", "cancelCall");
        checkCall(BLOCKED, "*672025550102", "cancelCall");
        checkCall(UNLISTED, "2025550108;2025550102", "placeCallUnmodified");
        checkCall(INBOUND_ONLY, "2025550104", "placeCallUnmodified");
    }

    @Test
    public void unreadableRulesCancelEligibleCall() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertTrue(context.getSharedPreferences("call_guard_private", Context.MODE_PRIVATE)
                .edit().putString("rules_json", "{").commit());
        checkCall(UNLISTED, "2025550108", "cancelCall");
        assertEquals("Rules were unavailable. The outgoing call was canceled.",
                new BlockStore(context).getLastError());
    }
}
