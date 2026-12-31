package org.vosk.demo;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class CredentialStore {
    private static final String KEY_ALIAS = "vosk_translation_aes";
    private static final String CIPHER = "AES/GCM/NoPadding";

    private final SharedPreferences preferences;

    CredentialStore(Context context) {
        preferences = context.getSharedPreferences("translation_credentials", Context.MODE_PRIVATE);
    }

    boolean hasKeys() {
        return preferences.contains("deepseek");
    }

    boolean hasLegacyKey() {
        return preferences.contains("encrypted");
    }

    void save(String token) throws Exception {
        if (!token.matches("[!-~]{8,512}")) throw new IOException("Invalid key format");
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        byte[] encrypted = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
        if (!preferences.edit().clear()
                .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                .putString("deepseek", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
            throw new IOException("Failed to save credentials");
        }
    }

    String load() {
        if (!hasKeys()) return null;
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            byte[] iv = Base64.decode(preferences.getString("iv", ""), Base64.NO_WRAP);
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
            byte[] ciphertext = Base64.decode(preferences.getString("deepseek", ""), Base64.NO_WRAP);
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception failure) {
            return null;
        }
    }

    void clear() throws Exception {
        if (!preferences.edit().clear().commit()) throw new IOException("Failed to clear credentials");
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        store.deleteEntry(KEY_ALIAS);
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (existing != null || !create) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
}
