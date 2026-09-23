// spotify_api.js - Spotify Web API Integration

// Helper to make authenticated requests to Spotify API
const fetchSpotify = async (endpoint, options = {}) => {
    const token = localStorage.getItem('spotify_access_token');
    if (!token) throw new Error("No Spotify access token found.");

    const defaultHeaders = {
        'Authorization': `Bearer ${token}`,
        'Content-Type': 'application/json'
    };

    const config = {
        ...options,
        headers: { ...defaultHeaders, ...options.headers }
    };

    const response = await fetch(`https://api.spotify.com${endpoint}`, config);
    
    // Handle token expiration (401)
    if (response.status === 401) {
        console.error("Spotify token expired or invalid.");
        localStorage.removeItem('spotify_access_token');
        alert("Spotifyの認証期限が切れました。再度「Spotifyに接続」を押してログインしてください。");
        window.location.reload();
        throw new Error("Token expired");
    }

    if (!response.ok) {
        throw new Error(`Spotify API Error: ${response.status} ${response.statusText}`);
    }

    // Some endpoints (like Pause/Play) return 204 No Content
    if (response.status === 204) return null;
    
    return await response.json();
};

// 1. Get User Profile (Useful to verify auth)
window.getSpotifyProfile = async () => {
    try {
        const data = await fetchSpotify('/v1/me');
        console.log("Logged in as:", data.display_name);
        return data;
    } catch (error) {
        console.error(error);
        return null;
    }
};

// 2. Search/Recommend Tracks by BPM (The Core Feature)
window.getRecommendationsByBPM = async (targetBpm) => {
    try {
        // Using Spotify's Recommendations API which allows target_tempo
        // Seed genres can be customized. Using energetic genres for walking.
        const seedGenres = "workout,pop,dance";
        const endpoint = `/v1/recommendations?limit=10&seed_genres=${seedGenres}&target_tempo=${targetBpm}`;
        
        const data = await fetchSpotify(endpoint);
        return data.tracks; // Array of track objects
    } catch (error) {
        console.error("Error getting recommendations by BPM:", error);
        return [];
    }
};

// 3. (Optional) Play a track using Spotify Connect
// Note: Requires a Spotify Premium account and an active Spotify device.
window.playSpotifyTrack = async (trackUri) => {
    try {
        await fetchSpotify('/v1/me/player/play', {
            method: 'PUT',
            body: JSON.stringify({
                uris: [trackUri]
            })
        });
        console.log("Playing track:", trackUri);
    } catch (error) {
        console.error("Playback failed (User might not have active device or Premium):", error);
    }
};
