package org.hms.prototype;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Stores face embeddings locally on-device in app private storage (never sent to a server)
 * and matches faces using cosine similarity.
 */
final class FaceStore {

    private static final String TAG = "HMS_FaceStore";
    private static final String FILE_NAME = "family_faces.json";

    private final File storageFile;

    FaceStore(Context context) {
        this.storageFile = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    synchronized void savePerson(String name, List<float[]> embeddings) throws IOException {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty() || embeddings == null || embeddings.isEmpty()) {
            throw new IllegalArgumentException("Name and embeddings must not be empty");
        }

        List<SavedPerson> people = loadAll();
        List<float[]> normalized = new ArrayList<>(embeddings.size());
        for (float[] vec : embeddings) {
            if (vec != null && vec.length > 0) {
                normalized.add(l2Normalize(vec));
            }
        }
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("No valid embeddings to save");
        }

        boolean replaced = false;
        for (int i = 0; i < people.size(); i++) {
            if (people.get(i).name.equalsIgnoreCase(cleanName)) {
                people.set(i, new SavedPerson(cleanName, normalized));
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            people.add(new SavedPerson(cleanName, normalized));
        }

        writeAll(people);
    }

    synchronized boolean isEmpty() {
        return loadAll().isEmpty();
    }

    synchronized int getSavedCount() {
        return loadAll().size();
    }

    synchronized List<SavedPerson> loadAll() {
        List<SavedPerson> people = new ArrayList<>();
        if (!storageFile.exists()) {
            return people;
        }

        try {
            String raw = readFile(storageFile);
            if (raw.isEmpty()) {
                return people;
            }
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                String name = obj.optString("name", "").trim();
                JSONArray embArray = obj.optJSONArray("embeddings");
                if (name.isEmpty() || embArray == null) {
                    continue;
                }
                List<float[]> vectors = new ArrayList<>(embArray.length());
                for (int j = 0; j < embArray.length(); j++) {
                    JSONArray vecJson = embArray.getJSONArray(j);
                    float[] vec = new float[vecJson.length()];
                    for (int k = 0; k < vecJson.length(); k++) {
                        vec[k] = (float) vecJson.getDouble(k);
                    }
                    vectors.add(vec);
                }
                if (!vectors.isEmpty()) {
                    people.add(new SavedPerson(name, vectors));
                }
            }
        } catch (IOException | JSONException e) {
            Log.e(TAG, "Failed to load saved faces: " + e.getClass().getSimpleName());
        }
        return people;
    }

    synchronized MatchResult findBestMatch(float[] queryEmbedding, float threshold) {
        if (queryEmbedding == null || queryEmbedding.length == 0) {
            return new MatchResult(null, 0f, false);
        }
        List<SavedPerson> people = loadAll();
        String bestName = null;
        float bestSimilarity = -1f;

        for (SavedPerson person : people) {
            for (float[] stored : person.embeddings) {
                float similarity = cosineSimilarity(queryEmbedding, stored);
                if (similarity > bestSimilarity) {
                    bestSimilarity = similarity;
                    bestName = person.name;
                }
            }
        }

        boolean matched = bestName != null && bestSimilarity >= threshold;
        return new MatchResult(matched ? bestName : null, Math.max(0f, bestSimilarity), matched);
    }

    static float cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0f;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        double denom = Math.sqrt(normA) * Math.sqrt(normB);
        if (denom <= 1e-12) {
            return 0f;
        }
        return (float) (dot / denom);
    }

    static float[] l2Normalize(float[] vector) {
        if (vector == null) {
            return null;
        }
        double normSq = 0.0;
        for (float v : vector) {
            normSq += v * v;
        }
        float[] out = new float[vector.length];
        double norm = Math.sqrt(normSq);
        if (norm <= 1e-12) {
            return out;
        }
        for (int i = 0; i < vector.length; i++) {
            out[i] = (float) (vector[i] / norm);
        }
        return out;
    }

    private void writeAll(List<SavedPerson> people) throws IOException {
        JSONArray array = new JSONArray();
        try {
            for (SavedPerson person : people) {
                JSONObject obj = new JSONObject();
                obj.put("name", person.name);
                JSONArray embArray = new JSONArray();
                for (float[] vec : person.embeddings) {
                    JSONArray vecJson = new JSONArray();
                    for (float v : vec) {
                        vecJson.put(v);
                    }
                    embArray.put(vecJson);
                }
                obj.put("embeddings", embArray);
                array.put(obj);
            }
        } catch (JSONException e) {
            throw new IOException("Failed to serialize faces", e);
        }

        try (FileOutputStream fos = new FileOutputStream(storageFile)) {
            fos.write(array.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String readFile(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int count;
            while ((count = fis.read(buf)) != -1) {
                out.write(buf, 0, count);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    static final class SavedPerson {
        final String name;
        final List<float[]> embeddings;

        SavedPerson(String name, List<float[]> embeddings) {
            this.name = name;
            this.embeddings = embeddings;
        }
    }

    static final class MatchResult {
        final String name;
        final float similarity;
        final boolean matched;

        MatchResult(String name, float similarity, boolean matched) {
            this.name = name;
            this.similarity = similarity;
            this.matched = matched;
        }
    }
}

