/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.productivity;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** A tiny activity solely used to select and read the current aShell text report. */
public final class GateImportActivity extends Activity {
    private static final int PICK_REPORT = 73;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain");
        startActivityForResult(picker, PICK_REPORT);
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_REPORT || resultCode != RESULT_OK || data == null || data.getData() == null) {
            finish();
            return;
        }
        final String report;
        try {
            report = readText(data.getData());
        } catch (IOException error) {
            show("Lecture du fichier impossible.");
            finish();
            return;
        }

        final Bundle request = new Bundle();
        request.putString(ProductivityGateProvider.EXTRA_REPORT, report);
        final Bundle response = getContentResolver().call(
                ProductivityGateProvider.URI, ProductivityGateProvider.METHOD_CLAIM, null, request);
        if (response == null || !response.getBoolean(ProductivityGateProvider.EXTRA_SUCCESS, false)) {
            show(response == null ? "Le registre YouTube est indisponible." :
                    response.getString(ProductivityGateProvider.EXTRA_MESSAGE, "Import refusé."));
            finish();
            return;
        }

        final String periodId = response.getString(ProductivityGateProvider.EXTRA_PERIOD_ID, "");
        final long creditMillis = response.getLong(ProductivityGateProvider.EXTRA_CREDIT_MS, 0);
        if (periodId.isEmpty() || creditMillis <= 0) {
            show("Le quota reçu est invalide.");
            finish();
            return;
        }
        final boolean newlyGranted = YouTubeProductivityPatch.grantQuota(periodId, creditMillis);
        final Bundle confirmation = new Bundle();
        confirmation.putString(ProductivityGateProvider.EXTRA_PERIOD_ID, periodId);
        getContentResolver().call(ProductivityGateProvider.URI, ProductivityGateProvider.METHOD_REDEEM, null, confirmation);
        if (newlyGranted) show("Quota YouTube ajouté : " + formatMinutes(creditMillis) + " min.");
        else show("Cette période est déjà comptée pour YouTube.");
        finish();
    }

    private String readText(Uri uri) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (input == null) throw new IOException("No input");
            final byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (output.size() + read > ShutdownReportParser.MAX_REPORT_CHARACTERS) throw new IOException("Too large");
                output.write(buffer, 0, read);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void show(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private static long formatMinutes(long milliseconds) {
        return milliseconds / 60_000L;
    }
}
