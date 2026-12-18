package app.blockheight.wear;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.wear.watchface.complications.data.ComplicationData;
import androidx.wear.watchface.complications.data.ComplicationText;
import androidx.wear.watchface.complications.data.ComplicationType;
import androidx.wear.watchface.complications.data.CountUpTimeReference;
import androidx.wear.watchface.complications.data.LongTextComplicationData;
import androidx.wear.watchface.complications.data.NoDataComplicationData;
import androidx.wear.watchface.complications.data.PlainComplicationText;
import androidx.wear.watchface.complications.data.ShortTextComplicationData;
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText;
import androidx.wear.watchface.complications.data.TimeDifferenceStyle;
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService;
import androidx.wear.watchface.complications.datasource.ComplicationRequest;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

/** Supplies the block height to any watch face that has a complication slot. */
public class HeightSource extends ComplicationDataSourceService {

    @Override
    public void onComplicationRequest(@NonNull ComplicationRequest request, @NonNull ComplicationRequestListener listener) {
        SharedPreferences p = Fetcher.prefs(this);
        ComplicationData data = build(request.getComplicationType(), p.getInt("h", -1), p.getLong("t", 0));
        try { listener.onComplicationData(data); } catch (RemoteException ignored) {}
        // Then ask the phone in the background; if the height changed, the face is told to refresh.
        Fetcher.fetchAsync(this, false, null);
    }

    @Nullable @Override
    public ComplicationData getPreviewData(@NonNull ComplicationType type) {
        return build(type, 880_000, System.currentTimeMillis() / 1000 - 240);
    }

    private ComplicationData build(ComplicationType type, int height, long blockTimeSec) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String full = Fetcher.format(height);
        ComplicationText desc = new PlainComplicationText.Builder("Bitcoin block " + full).build();
        ComplicationText age = blockTimeSec > 0
                ? new TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.SHORT_SINGLE_UNIT,
                        new CountUpTimeReference(Instant.ofEpochSecond(blockTimeSec)))
                    .setMinimumTimeUnit(TimeUnit.MINUTES).build()
                : new PlainComplicationText.Builder("BTC").build();

        if (type == ComplicationType.SHORT_TEXT) {
            String shortText = height >= 0 ? String.valueOf(height) : "—";   // 6 digits fit; commas don't
            return new ShortTextComplicationData.Builder(new PlainComplicationText.Builder(shortText).build(), desc)
                    .setTitle(age)
                    .setTapAction(open)
                    .build();
        }
        if (type == ComplicationType.LONG_TEXT) {
            return new LongTextComplicationData.Builder(new PlainComplicationText.Builder("Block " + full).build(), desc)
                    .setTitle(age)
                    .setTapAction(open)
                    .build();
        }
        return new NoDataComplicationData();
    }
}
