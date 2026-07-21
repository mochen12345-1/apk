package com.viaimgdloader55;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.util.HashSet;
import java.util.Set;

/**
 * 密码管理器（轻量版，无加密库依赖）
 */
public class PasswordManager {

    private static final String PREFS_NAME = "passwords";
    private final SharedPreferences prefs;

    public PasswordManager(Context context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public void saveCredentials(String domain, String usernameField, String usernameValue,
                                 String passwordField, String passwordValue) {
        String key = encode(domain + "|" + usernameField);
        String val = encode(usernameValue + "|||" + passwordField + "|||" + passwordValue);
        prefs.edit().putString(key, val).apply();
        Set<String> domains = prefs.getStringSet("__domains__", new HashSet<>());
        domains.add(domain);
        prefs.edit().putStringSet("__domains__", domains).apply();
    }

    public SavedCredentials getCredentials(String domain) {
        Set<String> domains = prefs.getStringSet("__domains__", new HashSet<>());
        if (!domains.contains(domain)) return null;
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(encode(domain + "|"))) {
                String val = prefs.getString(key, null);
                if (val != null) {
                    String decoded = decode(val);
                    if (decoded.contains("|||")) {
                        String[] parts = decoded.split("\\|\\|\\|");
                        if (parts.length == 3) {
                            SavedCredentials sc = new SavedCredentials();
                            sc.usernameField = decode(key).substring(domain.length() + 1);
                            sc.usernameValue = parts[0];
                            sc.passwordField = parts[1];
                            sc.passwordValue = parts[2];
                            sc.domain = domain;
                            return sc;
                        }
                    }
                }
            }
        }
        return null;
    }

    public boolean hasCredentials(String domain) {
        return prefs.getStringSet("__domains__", new HashSet<>()).contains(domain);
    }

    public Set<String> getSavedDomains() {
        return prefs.getStringSet("__domains__", new HashSet<>());
    }

    public void deleteCredentials(String domain, String usernameField) {
        prefs.edit().remove(encode(domain + "|" + usernameField)).apply();
        boolean hasOthers = false;
        for (String k : prefs.getAll().keySet()) {
            if (k.startsWith(encode(domain + "|"))) { hasOthers = true; break; }
        }
        if (!hasOthers) {
            Set<String> domains = prefs.getStringSet("__domains__", new HashSet<>());
            domains.remove(domain);
            prefs.edit().putStringSet("__domains__", domains).apply();
        }
    }

    public void clearAll() { prefs.edit().clear().apply(); }

    private String encode(String s) {
        return Base64.encodeToString(s.getBytes(), Base64.NO_WRAP);
    }
    private String decode(String s) {
        return new String(Base64.decode(s, Base64.NO_WRAP));
    }

    public static class SavedCredentials {
        public String domain, usernameField, usernameValue, passwordField, passwordValue;
        public boolean isValid() {
            return usernameValue != null && !usernameValue.isEmpty() &&
                   passwordValue != null && !passwordValue.isEmpty();
        }
    }
}
