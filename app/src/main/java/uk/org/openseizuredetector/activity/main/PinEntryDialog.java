package uk.org.openseizuredetector.activity.main;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDialogFragment;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.data.logging.Log;
import uk.org.openseizuredetector.webserver.NetworkAuthenticationHelper;

/**
 * PIN entry dialog for Network Data Source authentication.
 * 
 * This dialog allows users to enter a 6-digit PIN to authenticate with
 * the host device during Network Data Source setup or configuration.
 */
public class PinEntryDialog extends AppCompatDialogFragment {
    private static final String TAG = "PinEntryDialog";
    private static final String ARG_SERVER_IP = "server_ip";
    
    private String mServerIp;
    private PinEntryListener mListener;
    private EditText mPinInput;
    private Button mAuthButton;
    private ProgressBar mProgressBar;
    private TextView mStatusText;
    private boolean mAuthenticating = false;
    
    /**
     * Create a new PIN entry dialog.
     * 
     * @param serverIp IP address of the host device
     * @param listener Callback for authentication result
     * @return New PinEntryDialog instance
     */
    public static PinEntryDialog newInstance(String serverIp, PinEntryListener listener) {
        PinEntryDialog dialog = new PinEntryDialog();
        Bundle args = new Bundle();
        args.putString(ARG_SERVER_IP, serverIp);
        dialog.setArguments(args);
        dialog.mListener = listener;
        return dialog;
    }
    
    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            mServerIp = getArguments().getString(ARG_SERVER_IP);
        }
    }
    
    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext());
        
        // Create custom layout
        View view = requireActivity().getLayoutInflater().inflate(R.layout.dialog_pin_entry, null);
        mPinInput = view.findViewById(R.id.pin_input);
        mAuthButton = view.findViewById(R.id.auth_button);
        mProgressBar = view.findViewById(R.id.progress_bar);
        mStatusText = view.findViewById(R.id.status_text);
        
        // Setup PIN input field
        mPinInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                // Enable button only when 6 digits entered
                mAuthButton.setEnabled(s.length() == 6 && !mAuthenticating);
            }
            
            @Override
            public void afterTextChanged(Editable s) {}
        });
        
        mAuthButton.setOnClickListener(v -> attemptAuthentication());
        mAuthButton.setEnabled(false);
        
        builder.setView(view)
               .setTitle("Network Data Source Authentication")
               .setCancelable(!mAuthenticating)
               .setNegativeButton("Cancel", (dialog, which) -> {
                   if (!mAuthenticating) {
                       if (mListener != null) {
                           mListener.onPinEntryCancelled();
                       }
                   }
               });
        
        return builder.create();
    }
    
    /**
     * Attempt to authenticate using the entered PIN.
     */
    private void attemptAuthentication() {
        String pin = mPinInput.getText().toString().trim();
        
        if (pin.length() != 6 || !pin.matches("[0-9]{6}")) {
            showStatus("PIN must be 6 digits", false);
            return;
        }
        
        mAuthenticating = true;
        mAuthButton.setEnabled(false);
        mPinInput.setEnabled(false);
        mProgressBar.setVisibility(View.VISIBLE);
        mStatusText.setText("Authenticating...");
        mStatusText.setTextColor(requireContext().getColor(android.R.color.holo_blue_light));
        
        Log.i(TAG, "Attempting authentication with PIN: " + pin + " to server: " + mServerIp);
        
        NetworkAuthenticationHelper.authenticateWithPin(
            requireContext(),
            mServerIp,
            pin,
            token -> {
                requireActivity().runOnUiThread(() -> {
                    mAuthenticating = false;
                    mProgressBar.setVisibility(View.GONE);
                    
                    if (token != null) {
                        Log.i(TAG, "Authentication successful");
                        showStatus("Authentication successful!", true);
                        
                        // Dismiss dialog after a short delay
                        new Handler(Looper.getMainLooper()).postDelayed(() -> {
                            dismissAllowingStateLoss();
                            if (mListener != null) {
                                mListener.onPinEntrySuccess(token);
                            }
                        }, 1000);
                    } else {
                        Log.e(TAG, "Authentication failed");
                        showStatus("Authentication failed. Check PIN and try again.", false);
                        mAuthButton.setEnabled(true);
                        mPinInput.setEnabled(true);
                        mPinInput.setText("");
                    }
                });
            }
        );
    }
    
    /**
     * Show status message to the user.
     */
    private void showStatus(String message, boolean isSuccess) {
        if (mStatusText != null) {
            mStatusText.setText(message);
            int color = isSuccess ? 
                requireContext().getColor(android.R.color.holo_green_dark) :
                requireContext().getColor(android.R.color.holo_red_light);
            mStatusText.setTextColor(color);
        }
    }
    
    /**
     * Callback interface for PIN entry dialog results.
     */
    public interface PinEntryListener {
        /**
         * Called when user successfully enters a PIN and authenticates.
         * 
         * @param token The bearer token returned by the server
         */
        void onPinEntrySuccess(String token);
        
        /**
         * Called when user cancels the PIN entry dialog.
         */
        void onPinEntryCancelled();
    }
}
