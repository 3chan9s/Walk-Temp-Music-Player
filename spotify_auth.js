// spotify_auth.js - Spotify OAuth 2.0 PKCE Implementation

const clientId = '2552639345cc4235a30ae02d2f6ab63f'; 
// Use the current URL as redirect URI (removing query parameters or hash)
const redirectUri = window.location.origin + window.location.pathname;

const scope = 'user-read-private user-read-email streaming user-read-playback-state user-modify-playback-state user-library-read playlist-read-private';

const authUrl = new URL("https://accounts.spotify.com/authorize");
const tokenEndpoint = "https://accounts.spotify.com/api/token";

// PKCE Utility Functions
const generateRandomString = (length) => {
    const possible = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';
    const values = crypto.getRandomValues(new Uint8Array(length));
    return values.reduce((acc, x) => acc + possible[x % possible.length], "");
}

const sha256 = async (plain) => {
    const encoder = new TextEncoder();
    const data = encoder.encode(plain);
    return window.crypto.subtle.digest('SHA-256', data);
}

const base64encode = (input) => {
    return btoa(String.fromCharCode(...new Uint8Array(input)))
        .replace(/=/g, '')
        .replace(/\+/g, '-')
        .replace(/\//g, '_');
}

// 1. Redirect to Spotify Auth
window.authenticateSpotify = async () => {
    const codeVerifier = generateRandomString(64);
    window.localStorage.setItem('spotify_code_verifier', codeVerifier);

    const hashed = await sha256(codeVerifier);
    const codeChallenge = base64encode(hashed);

    const params = {
        response_type: 'code',
        client_id: clientId,
        scope: scope,
        code_challenge_method: 'S256',
        code_challenge: codeChallenge,
        redirect_uri: redirectUri,
    };

    authUrl.search = new URLSearchParams(params).toString();
    window.location.href = authUrl.toString();
}

// 2. Exchange Code for Token
const getToken = async (code) => {
    const codeVerifier = localStorage.getItem('spotify_code_verifier');

    const payload = {
        method: 'POST',
        headers: {
            'Content-Type': 'application/x-www-form-urlencoded',
        },
        body: new URLSearchParams({
            client_id: clientId,
            grant_type: 'authorization_code',
            code: code,
            redirect_uri: redirectUri,
            code_verifier: codeVerifier,
        }),
    };

    try {
        const response = await fetch(tokenEndpoint, payload);
        const data = await response.json();
        
        if (data.access_token) {
            localStorage.setItem('spotify_access_token', data.access_token);
            localStorage.setItem('spotify_refresh_token', data.refresh_token);
            console.log("Successfully authenticated with Spotify.");
            // Remove code from URL
            window.history.replaceState({}, document.title, window.location.pathname);
            checkAuthStatus();
        } else {
            console.error("Failed to get token:", data);
            alert("Spotify認証に失敗しました。ダッシュボードのRedirect URI設定を確認してください。");
        }
    } catch (error) {
        console.error("Error exchanging token:", error);
    }
}

// 3. Handle Auth Status
window.checkAuthStatus = () => {
    const token = localStorage.getItem('spotify_access_token');
    const loginBtn = document.getElementById('spotify-login-btn');
    
    if (token) {
        console.log("Spotify Token is present.");
        if (loginBtn) {
            loginBtn.innerHTML = `<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" class="lucide lucide-check-circle w-4 h-4" aria-hidden="true"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"></path><polyline points="22 4 12 14.01 9 11.01"></polyline></svg>接続済み`;
            loginBtn.classList.replace('bg-[#1DB954]', 'bg-slate-800');
            loginBtn.classList.replace('hover:bg-[#1ed760]', 'hover:bg-slate-700');
            loginBtn.classList.replace('text-slate-950', 'text-emerald-400');
        }
        
        // Add logout listener to let users re-auth if needed
        if (loginBtn) {
            loginBtn.onclick = () => {
                if (confirm("Spotifyからログアウトしますか？")) {
                    localStorage.removeItem('spotify_access_token');
                    localStorage.removeItem('spotify_refresh_token');
                    window.location.reload();
                }
            };
        }
    } else {
        if (loginBtn) {
            loginBtn.onclick = window.authenticateSpotify;
        }
    }
}

// 4. On Page Load, check for redirect or existing token
document.addEventListener('DOMContentLoaded', () => {
    const urlParams = new URLSearchParams(window.location.search);
    let code = urlParams.get('code');

    if (code) {
        // We have just been redirected back from Spotify
        getToken(code);
    } else {
        // Normal page load
        checkAuthStatus();
    }
});
