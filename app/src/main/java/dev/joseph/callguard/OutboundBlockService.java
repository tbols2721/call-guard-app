package dev.joseph.callguard;

import android.net.Uri;
import android.telecom.CallRedirectionService;
import android.telecom.PhoneAccountHandle;

/** Cancels matched Telecom calls without redirecting them or opening a user interface. */
public final class OutboundBlockService extends CallRedirectionService {
    // Telecom normally supplies E.164. If it does not, this first version interprets
    // national numbers in one explicit US dialing context. An entry's region describes
    // how it was saved; it must not be mistaken for the current SIM/dialing country.
    // Use full +country format for international calls and when traveling.
    private static final String OUTGOING_FALLBACK_REGION = "US";

    @Override
    public void onPlaceCall(
            Uri handle, PhoneAccountHandle initialPhoneAccount, boolean allowInteractiveResponse) {
        decide(handle);
    }

    /**
     * Compatible API 37 overload. It is intentionally not annotated @Override because this project
     * compiles against SDK 36. Its JVM method signature also overrides the newer method when run on
     * API 37. Full canonical destination matching uses handle; original suffix/extension text must
     * not change the destination match.
     */
    @SuppressWarnings("unused")
    public void onPlaceCall(
            Uri handle,
            Uri originalHandle,
            PhoneAccountHandle initialPhoneAccount,
            boolean allowInteractiveResponse) {
        decide(handle);
    }

    private void decide(Uri handle) {
        BlockStore store = new BlockStore(this);
        boolean matched = false;
        boolean readFailed = false;
        try {
            if (handle != null && "tel".equalsIgnoreCase(handle.getScheme())) {
                matched = store.blocksCarrierCall(handle.getSchemeSpecificPart(),
                        OUTGOING_FALLBACK_REGION, BlockStore.Direction.OUTBOUND);
            }
        } catch (RuntimeException exception) {
            // Refuse an eligible ordinary call when its rules are unavailable.
            // Record a generic error after replying; the UI exposes this state.
            readFailed = true;
        }

        // Exactly one reply, before logging, and without network or user-interaction waits.
        if (readFailed) {
            cancelCall();
            rememberError(store, "Rules were unavailable. The outgoing call was canceled.");
        } else if (matched) {
            cancelCall();
            AttemptLog.record(this, AttemptLog.Kind.OUT_CALL);
        } else {
            placeCallUnmodified();
        }
    }

    private static void rememberError(BlockStore store, String message) {
        try {
            store.recordError(message);
        } catch (RuntimeException exception) {
            // Storage may also be unavailable. Do not log sensitive data or send a second reply.
        }
    }
}
