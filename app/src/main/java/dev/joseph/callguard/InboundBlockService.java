package dev.joseph.callguard;

import android.net.Uri;
import android.telecom.Call;
import android.telecom.CallScreeningService;

/** Reject matching incoming carrier calls before the phone rings. */
public final class InboundBlockService extends CallScreeningService {
    @Override
    public void onScreenCall(Call.Details details) {
        if (details.getCallDirection() != Call.Details.DIRECTION_INCOMING) return;

        BlockStore store = new BlockStore(this);
        boolean matched = false;
        boolean readFailed = false;
        Uri handle = details.getHandle();
        if (handle != null && "tel".equalsIgnoreCase(handle.getScheme())) {
            try {
                matched = store.blocksCarrierCall(handle.getSchemeSpecificPart(), "US",
                        BlockStore.Direction.INBOUND);
            } catch (RuntimeException ex) {
                readFailed = true;
            }
        }
        CallResponse.Builder response = new CallResponse.Builder();
        if (matched)
            response.setDisallowCall(true).setRejectCall(true).setSkipNotification(true);
        respondToCall(details, response.build());
        try {
            if (matched) AttemptLog.record(this, AttemptLog.Kind.IN_CALL);
            if (readFailed)
                store.recordError(
                        "The number list was unavailable. The incoming call was allowed.");
        } catch (RuntimeException ex) {
            // Android already received the decision. Storage may be unavailable.
        }
    }
}
