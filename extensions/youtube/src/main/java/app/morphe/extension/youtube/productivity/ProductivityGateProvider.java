/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.productivity;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * The small shared journal used by the YouTube and Twitch guards. It is hosted by
 * YouTube so the same shutdown period can only unlock one of the two applications.
 */
public final class ProductivityGateProvider extends ContentProvider {
    public static final String AUTHORITY = "com.google.android.youtube.productivitygate";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);
    public static final String METHOD_CLAIM = "claim_shutdown_period";
    public static final String METHOD_REDEEM = "redeem_shutdown_period";
    public static final String EXTRA_REPORT = "report";
    public static final String EXTRA_PERIOD_ID = "period_id";
    public static final String EXTRA_CREDIT_MS = "credit_ms";
    public static final String EXTRA_SUCCESS = "success";
    public static final String EXTRA_MESSAGE = "message";

    private static final String YOUTUBE_PACKAGE = "com.google.android.youtube";
    private static final String TWITCH_PACKAGE = "tv.twitch.android.app";
    private static final String PREFERENCES = "morphe_productivity_shared_gate";
    private static final String KEY_DAY = "day";
    private static final String KEY_PERIOD_PREFIX = "period.";
    private static final String RECORD_SEPARATOR = "|";
    private static final String STATUS_PENDING = "pending";
    private static final String STATUS_REDEEMED = "redeemed";
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String ignored, Bundle extras) {
        final String caller = verifiedCallerPackage();
        if (caller == null) return failure("Cette application n’est pas autorisée à utiliser le quota.");
        if (METHOD_CLAIM.equals(method)) return claim(caller, extras);
        if (METHOD_REDEEM.equals(method)) return redeem(caller, extras);
        return failure("Demande de quota inconnue.");
    }

    private Bundle claim(String caller, Bundle extras) {
        final String report = extras == null ? null : extras.getString(EXTRA_REPORT);
        final ShutdownReportParser.Claim claim;
        try {
            claim = ShutdownReportParser.parseLatestEligible(report, today());
        } catch (ShutdownReportParser.ReportException error) {
            return failure(error.getMessage());
        }

        final SharedPreferences preferences = preferences();
        if (preferences == null) return failure("Le registre de quota est indisponible.");
        synchronized (this) {
            resetForToday(preferences);
            final String key = KEY_PERIOD_PREFIX + claim.periodId;
            final Record existing = Record.parse(preferences.getString(key, null));
            if (existing != null && !caller.equals(existing.packageName)) {
                final String usedBy = YOUTUBE_PACKAGE.equals(existing.packageName) ? "YouTube" : "Twitch";
                return failure("Cette dernière période a déjà été utilisée par " + usedBy + ".");
            }
            if (existing == null) {
                if (!preferences.edit().putString(key, Record.pending(caller, claim.creditMillis).serialize()).commit()) {
                    return failure("Impossible d’enregistrer cette période.");
                }
            }
            return success(claim.periodId, existing == null ? claim.creditMillis : existing.creditMillis);
        }
    }

    private Bundle redeem(String caller, Bundle extras) {
        final String periodId = extras == null ? null : extras.getString(EXTRA_PERIOD_ID);
        if (periodId == null || periodId.isEmpty()) return failure("La période à confirmer est absente.");
        final SharedPreferences preferences = preferences();
        if (preferences == null) return failure("Le registre de quota est indisponible.");
        synchronized (this) {
            resetForToday(preferences);
            final String key = KEY_PERIOD_PREFIX + periodId;
            final Record record = Record.parse(preferences.getString(key, null));
            if (record == null || !caller.equals(record.packageName)) {
                return failure("Cette période ne peut pas être confirmée par cette application.");
            }
            if (!STATUS_REDEEMED.equals(record.status)
                    && !preferences.edit().putString(key, record.redeemed().serialize()).commit()) {
                return failure("Impossible de confirmer cette période.");
            }
            return success(periodId, record.creditMillis);
        }
    }

    private String verifiedCallerPackage() {
        final Context context = getContext();
        if (context == null) return null;
        final int callingUid = Binder.getCallingUid();
        if (callingUid == Process.myUid()) return YOUTUBE_PACKAGE;
        final String[] packages = context.getPackageManager().getPackagesForUid(callingUid);
        if (packages == null) return null;
        for (String packageName : packages) {
            if (TWITCH_PACKAGE.equals(packageName)) return TWITCH_PACKAGE;
            if (YOUTUBE_PACKAGE.equals(packageName)) return YOUTUBE_PACKAGE;
        }
        return null;
    }

    private void resetForToday(SharedPreferences preferences) {
        final String day = today().toString();
        if (!day.equals(preferences.getString(KEY_DAY, ""))) {
            preferences.edit().clear().putString(KEY_DAY, day).commit();
        }
    }

    private SharedPreferences preferences() {
        final Context context = getContext();
        return context == null ? null : context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private static LocalDate today() {
        return LocalDate.now(PARIS);
    }

    private static Bundle success(String periodId, long creditMillis) {
        final Bundle result = new Bundle();
        result.putBoolean(EXTRA_SUCCESS, true);
        result.putString(EXTRA_PERIOD_ID, periodId);
        result.putLong(EXTRA_CREDIT_MS, creditMillis);
        return result;
    }

    private static Bundle failure(String message) {
        final Bundle result = new Bundle();
        result.putBoolean(EXTRA_SUCCESS, false);
        result.putString(EXTRA_MESSAGE, message);
        return result;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }

    private static final class Record {
        final String packageName;
        final long creditMillis;
        final String status;

        Record(String packageName, long creditMillis, String status) {
            this.packageName = packageName;
            this.creditMillis = creditMillis;
            this.status = status;
        }

        static Record pending(String packageName, long creditMillis) {
            return new Record(packageName, creditMillis, STATUS_PENDING);
        }

        static Record parse(String raw) {
            if (raw == null) return null;
            final String[] parts = raw.split("\\|", 3);
            if (parts.length != 3 || (!YOUTUBE_PACKAGE.equals(parts[0]) && !TWITCH_PACKAGE.equals(parts[0]))) return null;
            try {
                final long credit = Long.parseLong(parts[1]);
                if (credit <= 0 || (!STATUS_PENDING.equals(parts[2]) && !STATUS_REDEEMED.equals(parts[2]))) return null;
                return new Record(parts[0], credit, parts[2]);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }

        Record redeemed() {
            return new Record(packageName, creditMillis, STATUS_REDEEMED);
        }

        String serialize() {
            return packageName + RECORD_SEPARATOR + creditMillis + RECORD_SEPARATOR + status;
        }
    }
}
