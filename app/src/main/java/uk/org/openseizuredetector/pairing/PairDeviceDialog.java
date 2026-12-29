package uk.org.openseizuredetector.pairing;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.EnumMap;
import java.util.Map;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.utils.OsdUtil;

/**
 * Transmitting phone: "Add device".  Asks for a name, then shows a QR code containing the
 * secret for a new paired device.  The code expires after 10 minutes if it is not used.
 *
 * The context must be an Activity context (it is used to show dialogs).
 */
public final class PairDeviceDialog {
    private static final int SERVER_PORT = 8080;
    private static final int QR_SIZE_PX = 720;

    private PairDeviceDialog() {
    }

    public static void show(final Context ctx) {
        final EditText nameInput = new EditText(ctx);
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        nameInput.setHint(R.string.pair_device_name_hint);
        int pad = dp(ctx, 20);
        LinearLayout box = new LinearLayout(ctx);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(nameInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.pair_add_title)
                .setMessage(R.string.pair_add_message)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) ->
                        showCode(ctx, nameInput.getText().toString()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void showCode(final Context ctx, String deviceName) {
        Handler ui = new Handler(Looper.getMainLooper());
        String ip = new OsdUtil(ctx, ui).getLocalIpAddress();
        if (ip == null) {
            Toast.makeText(ctx, R.string.pair_no_wifi, Toast.LENGTH_LONG).show();
            return;
        }

        final PairedDeviceStore store = PairedDeviceStore.getInstance(ctx);
        final PairedDeviceStore.Offer offer = store.createPending(deviceName);
        String code = new PairingPayload(ip, SERVER_PORT, offer.device.id, offer.key,
                android.os.Build.MODEL == null ? "" : android.os.Build.MODEL).toUri();

        Bitmap qr;
        try {
            qr = makeQr(code);
        } catch (WriterException e) {
            store.revoke(offer.device.id);
            Toast.makeText(ctx, R.string.pair_qr_failed, Toast.LENGTH_LONG).show();
            return;
        }

        int pad = dp(ctx, 16);
        final TextView status = new TextView(ctx);
        status.setText(R.string.pair_waiting);
        status.setPadding(0, pad / 2, 0, pad / 2);
        ImageView image = new ImageView(ctx);
        image.setImageBitmap(qr);
        image.setAdjustViewBounds(true);
        image.setBackgroundColor(Color.WHITE);   // keep the code readable in dark mode
        TextView manual = new TextView(ctx);
        manual.setText(ctx.getString(R.string.pair_manual_code, code));
        manual.setTextIsSelectable(true);
        manual.setTextSize(11);
        manual.setPadding(0, pad / 2, 0, 0);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad / 2, pad, 0);
        root.addView(status);
        root.addView(image, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(manual);

        final AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(ctx.getString(R.string.pair_show_title, offer.device.name))
                .setView(root)
                .setPositiveButton(R.string.pair_done, null)
                .setNeutralButton(R.string.pair_cancel_pairing, (d, w) -> store.revoke(offer.device.id))
                .show();

        // Tell the user as soon as the other phone has connected.
        final Runnable check = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing()) return;
                for (PairedDeviceStore.Device d : store.list()) {
                    if (d.id.equals(offer.device.id) && !d.isPending()) {
                        status.setText(ctx.getString(R.string.pair_success_named, d.name));
                        return;
                    }
                }
                ui.postDelayed(this, 1000);
            }
        };
        ui.postDelayed(check, 1000);
    }

    private static Bitmap makeQr(String text) throws WriterException {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.MARGIN, 2);
        BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, QR_SIZE_PX, QR_SIZE_PX, hints);
        int w = m.getWidth(), h = m.getHeight();
        int[] pixels = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                pixels[y * w + x] = m.get(x, y) ? Color.BLACK : Color.WHITE;
            }
        }
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bmp.setPixels(pixels, 0, w, 0, 0, w, h);
        return bmp;
    }

    private static int dp(Context ctx, int dp) {
        return (int) (dp * ctx.getResources().getDisplayMetrics().density);
    }
}
