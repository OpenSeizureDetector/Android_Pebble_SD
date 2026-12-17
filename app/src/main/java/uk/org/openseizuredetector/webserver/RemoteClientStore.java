package uk.org.openseizuredetector.webserver;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import uk.org.openseizuredetector.data.logging.Log;

/**
 * Stores the bearer tokens issued to remote devices that have paired with the web server.
 *
 * Each client has its own token and an id, so clients can be listed and removed individually
 * in future. Records are kept under {@link #PREF_KEY}, separate from the "webApiAuthToken"
 * preference, which is also used for the data-sharing login on this device.
 */
public final class RemoteClientStore {
    private static final String TAG = "RemoteClientStore";
    public static final String PREF_KEY = "webRemoteClients";

    private RemoteClientStore() {
    }

    public static final class Client {
        public final String id;
        public final String token;
        public final String label;
        public final long createdAt;

        Client(String id, String token, String label, long createdAt) {
            this.id = id;
            this.token = token;
            this.label = label;
            this.createdAt = createdAt;
        }
    }

    /**
     * Record a newly issued token for a paired device.
     *
     * @param label a description of the client, e.g. its IP address
     * @return the id of the new client record
     */
    public static synchronized String addClient(Context context, String token, String label) {
        String id = UUID.randomUUID().toString();
        List<Client> clients = getClients(context);
        clients.add(new Client(id, token, label, System.currentTimeMillis()));
        save(context, clients);
        Log.i(TAG, "addClient() - client " + id + " added: " + label);
        return id;
    }

    /**
     * @return true only if the token matches a stored client. An empty store rejects every token.
     */
    public static synchronized boolean isValidToken(Context context, String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        for (Client client : getClients(context)) {
            if (client.token.equals(token)) {
                return true;
            }
        }
        return false;
    }

    public static synchronized List<Client> getClients(Context context) {
        List<Client> clients = new ArrayList<>();
        String json = prefs(context).getString(PREF_KEY, null);
        if (json == null || json.isEmpty()) {
            return clients;
        }
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                clients.add(new Client(
                        o.getString("id"),
                        o.getString("token"),
                        o.optString("label", ""),
                        o.optLong("createdAt", 0)));
            }
        } catch (Exception e) {
            Log.e(TAG, "getClients() - error reading client list: " + e.toString());
        }
        return clients;
    }

    /**
     * Forget one paired device. It must pair again with a PIN.
     */
    public static synchronized void removeClient(Context context, String id) {
        List<Client> remaining = new ArrayList<>();
        for (Client client : getClients(context)) {
            if (!client.id.equals(id)) {
                remaining.add(client);
            }
        }
        save(context, remaining);
        Log.i(TAG, "removeClient() - client " + id + " removed");
    }

    /**
     * Forget every paired device. They must pair again with a PIN.
     */
    public static synchronized void clearAll(Context context) {
        prefs(context).edit().remove(PREF_KEY).apply();
        Log.i(TAG, "clearAll() - all remote clients removed");
    }

    private static void save(Context context, List<Client> clients) {
        JSONArray array = new JSONArray();
        try {
            for (Client client : clients) {
                JSONObject o = new JSONObject();
                o.put("id", client.id);
                o.put("token", client.token);
                o.put("label", client.label);
                o.put("createdAt", client.createdAt);
                array.put(o);
            }
        } catch (Exception e) {
            Log.e(TAG, "save() - error building client list: " + e.toString());
            return;
        }
        prefs(context).edit().putString(PREF_KEY, array.toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }
}
