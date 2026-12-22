package uk.org.openseizuredetector.activity.settings;

import android.os.Bundle;

import androidx.preference.PreferenceFragmentCompat;

/**
 * Generic settings page that displays the preferences XML resource passed to {@link #newInstance(int)}.
 */
public class XmlPrefsFragment extends PreferenceFragmentCompat {
    private static final String ARG_XML_RES = "xml_res";

    public static XmlPrefsFragment newInstance(int xmlRes) {
        XmlPrefsFragment fragment = new XmlPrefsFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_XML_RES, xmlRes);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(requireArguments().getInt(ARG_XML_RES), rootKey);
    }
}
