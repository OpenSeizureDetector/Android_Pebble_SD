/**
 * Open Seizure Detector - Authentication Token Manager
 * 
 * Handles:
 * - Token storage/retrieval from localStorage
 * - Token injection into API requests via Authorization headers
 * - Token expiration checking
 * - Graceful fallback when authentication is not required
 */

const OsdAuth = (() => {
    const TOKEN_KEY = 'osd_token';
    const TOKEN_EXPIRY_KEY = 'osd_token_expiry';
    
    // Token lifetime: 24 hours (must match server's expiresIn value)
    const TOKEN_LIFETIME_MS = 86400 * 1000;
    
    let cachedToken = null;
    
    /**
     * Initialize authentication state.
     * Call once on page load to restore cached token.
     */
    function init() {
        try {
            cachedToken = localStorage.getItem(TOKEN_KEY);
            
            if (cachedToken) {
                console.log('[OsdAuth] Token restored from localStorage');
                // Validate token hasn't expired
                if (isTokenExpired()) {
                    console.warn('[OsdAuth] Cached token has expired');
                    clearToken();
                    cachedToken = null;
                }
            }
        } catch (e) {
            console.warn('[OsdAuth] localStorage not available:', e);
        }
    }
    
    /**
     * Store token and expiry time.
     * Called after successful PIN authentication.
     * 
     * @param {string} token - Bearer token from server
     * @param {number} expiresIn - Lifetime in seconds (from server response)
     */
    function setToken(token, expiresIn) {
        if (!token) {
            console.error('[OsdAuth] Cannot set empty token');
            return false;
        }
        
        cachedToken = token;
        const expiryTime = Date.now() + (expiresIn * 1000);
        
        try {
            localStorage.setItem(TOKEN_KEY, token);
            localStorage.setItem(TOKEN_EXPIRY_KEY, expiryTime.toString());
            console.log('[OsdAuth] Token stored. Expires in', expiresIn, 'seconds');
            return true;
        } catch (e) {
            console.error('[OsdAuth] Failed to store token:', e);
            return false;
        }
    }
    
    /**
     * Get the current cached token.
     * Returns null if no token or token expired.
     * 
     * @returns {string|null}
     */
    function getToken() {
        if (!cachedToken) {
            return null;
        }
        
        if (isTokenExpired()) {
            console.warn('[OsdAuth] Token expired, clearing');
            clearToken();
            return null;
        }
        
        return cachedToken;
    }
    
    /**
     * Check if the cached token has expired.
     * 
     * @returns {boolean}
     */
    function isTokenExpired() {
        try {
            const expiryStr = localStorage.getItem(TOKEN_EXPIRY_KEY);
            if (!expiryStr) {
                return false;  // No expiry time set
            }
            
            const expiry = parseInt(expiryStr, 10);
            const isExpired = Date.now() > expiry;
            
            if (isExpired) {
                console.log('[OsdAuth] Token expiry check: expired at', new Date(expiry).toISOString());
            }
            
            return isExpired;
        } catch (e) {
            console.warn('[OsdAuth] Error checking token expiry:', e);
            return false;
        }
    }
    
    /**
     * Clear the cached token.
     */
    function clearToken() {
        cachedToken = null;
        try {
            localStorage.removeItem(TOKEN_KEY);
            localStorage.removeItem(TOKEN_EXPIRY_KEY);
            console.log('[OsdAuth] Token cleared');
        } catch (e) {
            console.error('[OsdAuth] Failed to clear token:', e);
        }
    }
    
    /**
     * Check if we have a valid token.
     * 
     * @returns {boolean}
     */
    function hasValidToken() {
        return getToken() !== null;
    }
    
    /**
     * Get the Authorization header value for API requests.
     * Returns "Bearer <token>" or null if no token.
     * 
     * @returns {string|null}
     */
    function getAuthHeader() {
        const token = getToken();
        return token ? 'Bearer ' + token : null;
    }
    
    /**
     * Global jQuery AJAX prefilter to inject token into all requests.
     * Call this during initialization to set up automatic token injection.
     * This ensures every $.ajax() call includes the Authorization header if a token exists.
     */
    function setupAjaxInterceptor() {
        if (typeof jQuery === 'undefined' && typeof $ === 'undefined') {
            console.warn('[OsdAuth] jQuery not available, skipping AJAX interceptor');
            return;
        }
        
        const jq = typeof jQuery !== 'undefined' ? jQuery : $;
        
        jq.ajaxSetup({
            beforeSend: function(xhr, settings) {
                const authHeader = getAuthHeader();
                if (authHeader) {
                    xhr.setRequestHeader('Authorization', authHeader);
                    console.log('[OsdAuth] Authorization header added to', settings.url);
                }
            }
        });
        
        console.log('[OsdAuth] jQuery AJAX interceptor installed');
    }
    
    /**
     * Handle authentication form submission and token storage.
     * Call this from the authentication form after successful PIN entry.
     * 
     * @param {string} pin - 6-digit PIN from user
     * @param {function} onSuccess - Callback on successful authentication
     * @param {function} onError - Callback on error (receives error message)
     */
    function authenticateWithPin(pin, onSuccess, onError) {
        if (!pin || !/^\d{6}$/.test(pin)) {
            if (onError) onError('PIN must be 6 digits');
            return;
        }
        
        fetch('/auth/connect', {
            method: 'POST',
            headers: {
                'Content-Type': 'application/json'
            },
            body: JSON.stringify({ pin: pin })
        })
        .then(resp => {
            if (!resp.ok) {
                return resp.json().then(data => {
                    throw new Error(data.message || 'Authentication failed');
                }).catch(e => {
                    throw new Error('Authentication failed');
                });
            }
            return resp.json();
        })
        .then(data => {
            if (data.status === 'ok' && data.token) {
                setToken(data.token, data.expiresIn || 86400);
                console.log('[OsdAuth] Authentication successful');
                if (onSuccess) onSuccess();
            } else {
                throw new Error(data.message || 'Invalid response from server');
            }
        })
        .catch(err => {
            console.error('[OsdAuth] Authentication error:', err);
            if (onError) onError(err.message || 'Authentication failed');
        });
    }
    
    /**
     * Get token expiration time as ISO string.
     * Useful for debugging.
     * 
     * @returns {string|null}
     */
    function getTokenExpiryTime() {
        try {
            const expiryStr = localStorage.getItem(TOKEN_EXPIRY_KEY);
            if (!expiryStr) return null;
            return new Date(parseInt(expiryStr, 10)).toISOString();
        } catch (e) {
            return null;
        }
    }
    
    /**
     * Get debug info about current auth state.
     * Useful for logging and troubleshooting.
     * 
     * @returns {object}
     */
    function getDebugInfo() {
        return {
            hasToken: hasValidToken(),
            tokenExpiry: getTokenExpiryTime(),
            tokenLength: cachedToken ? cachedToken.length : 0
        };
    }
    
    // Public API
    return {
        init,
        setToken,
        getToken,
        getAuthHeader,
        clearToken,
        hasValidToken,
        isTokenExpired,
        setupAjaxInterceptor,
        authenticateWithPin,
        getTokenExpiryTime,
        getDebugInfo
    };
})();

// Auto-initialize on script load
if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => OsdAuth.init());
} else {
    // If this script is loaded after DOM is ready, init immediately
    OsdAuth.init();
}
