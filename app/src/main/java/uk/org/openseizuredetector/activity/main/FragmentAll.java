package uk.org.openseizuredetector.activity.main;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentContainerView;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.List;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.data.logging.Log;
import uk.org.openseizuredetector.utils.PreferenceUtils;

/**
 * The "ALL" tab: every section (OSD, Flap, ML, HR, Fall, system status, signal strength graph,
 * battery graph) stacked in one scrolling list, in the order the user chose in Settings -
 * General. The other tabs are unchanged.
 *
 * Settings that apply to this tab only (see AdvancedSections): the order of the sections,
 * "Show all algorithms" (also list algorithms that are not selected) and "Graphs over
 * 10 minutes" (real time or 10 minute graphs).
 *
 * Each section is an ordinary fragment of this fragment's child fragment manager, marked as a
 * section of the ALL tab through the argument FragmentOsdBaseClass.ARG_IN_ALL.
 */
public class FragmentAll extends FragmentOsdBaseClass {
    private static final String SECTION_TAG_PREFIX = "section_";
    private static final int MAX_RETRIES = 6;

    private LinearLayout mContainer;
    /** The sections currently built, as text, so rebuildSections() can skip needless rebuilds. */
    private String mSignature = "";
    private int mRetryCount = 0;

    public FragmentAll() {
        // Required empty public constructor
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TAG = "FragmentAll";
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_all, container, false);
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mContainer = view.findViewById(R.id.all_sections_container);
        mSignature = "";
        // After a screen rotation etc. the framework restores the section fragments but not the
        // containers (they are created at run time): drop them, onResume() builds them again.
        removeSectionFragments();
    }

    @Override
    public void onResume() {
        super.onResume();
        mRetryCount = 0;
        rebuildSections();
        // The server connection is made asynchronously: look again shortly in case the list of
        // active algorithms was only available from the stored preferences until now.
        updateUiHandler.postDelayed(mRecheck, 1500);
    }

    @Override
    public void onPause() {
        updateUiHandler.removeCallbacks(mRecheck);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        updateUiHandler.removeCallbacks(mRecheck);
        mContainer = null;
        super.onDestroyView();
    }

    private final Runnable mRecheck = new Runnable() {
        @Override
        public void run() {
            rebuildSections();
        }
    };

    // This fragment has nothing of its own to draw: the sections do that.
    @Override
    protected void updateUi() {
    }

    @Override
    protected void updateUiOnNewData() {
    }

    @Override
    protected void updateUiFast() {
    }

    /**
     * Returns the ids (AdvancedSections.OSD ... FALL) of the algorithms that are switched on.
     * NOTE:  This uses the algorithms the bound server reports or, if the server is not bound
     *        yet, the stored shared preferences. This is appropriate if this instance is the
     *        'main' OSD instance, but not for a Network Datasource where the algorithms are not
     *        running in this instance.   FIXME - provide reference.
     */
    private List<Integer> getActiveAlgorithmSections(SharedPreferences prefs) {
        List<Integer> active = new ArrayList<>();
        if (mConnection != null && mConnection.mBound && mConnection.mSdServer != null
                && mConnection.mSdServer.mSdData != null) {
            if (mConnection.mSdServer.mSdData.mOsdAlarmActive) active.add(AdvancedSections.OSD);
            if (mConnection.mSdServer.mSdData.mFlapAlarmActive) active.add(AdvancedSections.FLAP);
            if (mConnection.mSdServer.mSdData.mCnnAlarmActive) active.add(AdvancedSections.ML);
            if (mConnection.mSdServer.mSdData.mHRAlarmActive) active.add(AdvancedSections.HR);
            if (mConnection.mSdServer.mSdData.mFallActive) active.add(AdvancedSections.FALL);
        } else {
            Log.d(TAG, "getActiveAlgorithmSections() - server not bound, using preferences");
            for (int id : new int[]{AdvancedSections.OSD, AdvancedSections.FLAP, AdvancedSections.ML,
                    AdvancedSections.HR, AdvancedSections.FALL}) {
                if (PreferenceUtils.getBooleanFromXml(prefs, AdvancedSections.algorithmPrefKey(id))) {
                    active.add(id);
                }
            }
        }
        return active;
    }

    /** The sections to show, in the order the user has chosen. */
    private List<Integer> buildSectionList(SharedPreferences prefs) {
        List<Integer> active = getActiveAlgorithmSections(prefs);
        boolean showAll = AdvancedSections.isShowAllAlgs(prefs);
        List<Integer> sections = new ArrayList<>();
        for (int id : AdvancedSections.getOrder(prefs)) {
            if (!AdvancedSections.isAlgorithm(id) || showAll || active.contains(id)) {
                sections.add(id);
            }
        }
        return sections;
    }

    private void removeSectionFragments() {
        if (!isAdded()) return;
        FragmentManager fm = getChildFragmentManager();
        FragmentTransaction ft = null;
        for (Fragment f : fm.getFragments()) {
            if (f.getTag() != null && f.getTag().startsWith(SECTION_TAG_PREFIX)) {
                if (ft == null) ft = fm.beginTransaction().setReorderingAllowed(true);
                ft.remove(f);
            }
        }
        if (ft != null) {
            ft.commitNowAllowingStateLoss();
        }
    }

    /**
     * (Re)builds the list of sections, one FragmentContainerView per section. Does nothing if
     * the list is unchanged since the last call.
     */
    private void rebuildSections() {
        if (mContainer == null || !isAdded() || getContext() == null) {
            return;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
        List<Integer> sections = buildSectionList(prefs);

        // If the server has only just (re)started its algorithm states may not be set yet, so
        // the list could be too short. Look again a few times (fixes Issue #339).
        boolean noAlgorithm = true;
        for (int id : sections) {
            if (AdvancedSections.isAlgorithm(id)) noAlgorithm = false;
        }
        if (!AdvancedSections.isShowAllAlgs(prefs) && noAlgorithm && mRetryCount < MAX_RETRIES) {
            mRetryCount++;
            Log.w(TAG, "rebuildSections() - no algorithm is active yet (server may still be starting) - looking again in 2000ms");
            updateUiHandler.postDelayed(mRecheck, 2000);
        }

        // The graph mode is part of the signature: the section fragments (and their graphs) are
        // created afresh when it changes, because GraphView keeps label-step state between redraws.
        String signature = sections.toString() + "|10min=" + AdvancedSections.isHistoryMode(prefs);
        if (signature.equals(mSignature)) {
            return;
        }
        Log.i(TAG, "rebuildSections() - sections: " + signature);

        removeSectionFragments();
        mContainer.removeAllViews();

        FragmentManager fm = getChildFragmentManager();
        FragmentTransaction ft = fm.beginTransaction().setReorderingAllowed(true);
        float density = getResources().getDisplayMetrics().density;
        boolean first = true;
        for (int id : sections) {
            Fragment fragment = AdvancedSections.createFragment(id);
            if (fragment == null) continue;
            if (!first) {
                // thin divider between the sections
                View divider = new View(requireContext());
                divider.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(density))));
                divider.setBackgroundColor(Color.argb(60, 128, 128, 128));
                mContainer.addView(divider);
            }
            first = false;
            FragmentContainerView container = new FragmentContainerView(requireContext());
            container.setId(View.generateViewId());
            container.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            mContainer.addView(container);
            ft.add(container.getId(), fragment, SECTION_TAG_PREFIX + id);
        }
        ft.commitNowAllowingStateLoss();
        mSignature = signature;
    }
}
