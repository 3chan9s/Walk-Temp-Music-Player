import express from "express";
import path from "path";
import { createServer as createViteServer } from "vite";
import dotenv from "dotenv";

dotenv.config();

async function startServer() {
  const app = express();
  const PORT = 3000;

  // Middleware to parse JSON bodies
  app.use(express.json());

  // Disable caching for all Spotify API endpoints to ensure state handles correctly
  app.use("/api/spotify", (req, res, next) => {
    res.setHeader("Cache-Control", "no-store, no-cache, must-revalidate, private");
    next();
  });

  // API Route: Spotify Credentials Status Check
  app.get("/api/spotify/status", (req, res) => {
    const isConfigured = !!(process.env.SPOTIFY_CLIENT_ID && process.env.SPOTIFY_CLIENT_SECRET);
    res.json({ configured: isConfigured });
  });

  // Simple Utility to parse HTTP Cookie header
  function parseCookies(cookieHeader: string | undefined): Record<string, string> {
    const list: Record<string, string> = {};
    if (!cookieHeader) return list;
    cookieHeader.split(';').forEach((cookie) => {
      const parts = cookie.split('=');
      const name = parts.shift()?.trim();
      if (name) {
        list[name] = decodeURIComponent(parts.join('='));
      }
    });
    return list;
  }

  // Construct Dynamic Callback Redirect URI relative to APP_URL or Host
  function getRedirectUri(req: any) {
    if (process.env.APP_URL) {
      // Force secure redirect uri unless local development
      const origin = process.env.APP_URL.includes('localhost') 
        ? process.env.APP_URL 
        : process.env.APP_URL.replace(/^http:\/\//i, 'https://');
      return `${origin}/auth/spotify/callback`;
    }
    const host = req.get('host') || "";
    const protocol = (host.includes('localhost') || host.includes('127.0.0.1')) ? 'http' : 'https';
    return `${protocol}://${host}/auth/spotify/callback`;
  }

  // API to fetch instructions on Redirect URIs
  app.get("/api/spotify/config-info", (req, res) => {
    const host = req.get('host') || "";
    const devUrl = "https://ais-dev-btlpg2y4zi6n7tv2y56azy-910164844941.asia-east1.run.app/auth/spotify/callback";
    const preUrl = "https://ais-pre-btlpg2y4zi6n7tv2y56azy-910164844941.asia-east1.run.app/auth/spotify/callback";
    const localUrl = "http://localhost:3000/auth/spotify/callback";

    res.json({
      devRedirectUri: devUrl,
      preRedirectUri: preUrl,
      localRedirectUri: localUrl,
      currentRedirectUri: getRedirectUri(req)
    });
  });

  // Spotify Auth Token state (Client Credentials)
  let token: string | null = null;
  let expiresAt = 0;

  async function getSpotifyToken() {
    const clientId = process.env.SPOTIFY_CLIENT_ID;
    const clientSecret = process.env.SPOTIFY_CLIENT_SECRET;
    
    if (!clientId || !clientSecret) {
      return null;
    }
    
    const now = Date.now();
    if (token && now < expiresAt) {
      return token;
    }
    
    try {
      const authString = Buffer.from(`${clientId}:${clientSecret}`).toString('base64');
      const response = await fetch('https://accounts.spotify.com/api/token', {
        method: 'POST',
        headers: {
          'Authorization': `Basic ${authString}`,
          'Content-Type': 'application/x-www-form-urlencoded',
        },
        body: 'grant_type=client_credentials',
      });
      
      if (!response.ok) {
        console.error('Failed to fetch Spotify token:', await response.text());
        return null;
      }
      
      const data = await response.json();
      token = data.access_token;
      expiresAt = now + (data.expires_in - 60) * 1000; // Buffer of 60 seconds
      return token;
    } catch (error) {
      console.error('Error fetching Spotify token:', error);
      return null;
    }
  }

  // SPOTIFY USER AUTH FLOW ENDPOINTS
  app.get("/api/auth/spotify/url", (req, res) => {
    const clientId = process.env.SPOTIFY_CLIENT_ID;
    if (!clientId) {
      return res.status(400).json({ error: "SPOTIFY_CLIENT_ID is not configured in .env" });
    }

    const redirectUri = getRedirectUri(req);
    const scope = "playlist-read-private playlist-read-collaborative user-library-read streaming user-read-email user-read-private user-modify-playback-state";
    
    const params = new URLSearchParams({
      client_id: clientId,
      response_type: "code",
      redirect_uri: redirectUri,
      scope: scope,
      show_dialog: "true"
    });

    res.json({ url: `https://accounts.spotify.com/authorize?${params.toString()}` });
  });

  // Spotify User login exchange callback
  app.get(["/auth/spotify/callback", "/auth/spotify/callback/"], async (req, res) => {
    const { code, error } = req.query;
    
    if (error) {
      return res.send(`
        <html>
          <body>
            <script>
              if (window.opener) {
                window.opener.postMessage({ type: 'OAUTH_AUTH_FAILURE', error: '${error}' }, '*');
                window.close();
              } else {
                window.location.href = '/';
              }
            </script>
            <p>Authentication failed: ${error}. Closing window...</p>
          </body>
        </html>
      `);
    }

    const clientId = process.env.SPOTIFY_CLIENT_ID;
    const clientSecret = process.env.SPOTIFY_CLIENT_SECRET;
    
    if (!clientId || !clientSecret || !code) {
      return res.status(400).send("Configuration credentials or auth code is missing.");
    }

    try {
      const authString = Buffer.from(`${clientId}:${clientSecret}`).toString('base64');
      const response = await fetch('https://accounts.spotify.com/api/token', {
        method: 'POST',
        headers: {
          'Authorization': `Basic ${authString}`,
          'Content-Type': 'application/x-www-form-urlencoded',
        },
        body: new URLSearchParams({
          grant_type: 'authorization_code',
          code: code as string,
          redirect_uri: getRedirectUri(req)
        }).toString(),
      });

      if (!response.ok) {
        throw new Error(`Token exchange failed with status ${response.status}`);
      }

      const data = await response.json();
      
      // Store tokens inside secure SameSite=None cookies for cross-origin preview frames
      const userToken = data.access_token;
      const refreshToken = data.refresh_token;

      res.setHeader('Set-Cookie', [
        `spotify_user_token=${userToken}; Path=/; Max-Age=${data.expires_in}; Secure; SameSite=None; HttpOnly`,
        ...(refreshToken ? [`spotify_refresh_token=${refreshToken}; Path=/; Max-Age=31536000; Secure; SameSite=None; HttpOnly`] : [])
      ]);

      res.send(`
        <html>
          <body>
            <script>
              if (window.opener) {
                window.opener.postMessage({ type: 'OAUTH_AUTH_SUCCESS' }, '*');
                window.close();
              } else {
                window.location.href = '/';
              }
            </script>
            <p>Authentication successful. This window should close automatically.</p>
          </body>
        </html>
      `);
    } catch (err: any) {
      console.error("Callback OAuth exchange error:", err);
      res.status(500).send(`Authentication error: ${err.message || err}`);
    }
  });

  // Refresh Spotify User Access Token helper
  async function refreshSpotifyUserToken(refreshToken: string) {
    const clientId = process.env.SPOTIFY_CLIENT_ID;
    const clientSecret = process.env.SPOTIFY_CLIENT_SECRET;
    if (!clientId || !clientSecret) return null;

    try {
      const authString = Buffer.from(`${clientId}:${clientSecret}`).toString('base64');
      const response = await fetch('https://accounts.spotify.com/api/token', {
        method: 'POST',
        headers: {
          'Authorization': `Basic ${authString}`,
          'Content-Type': 'application/x-www-form-urlencoded',
        },
        body: new URLSearchParams({
          grant_type: 'refresh_token',
          refresh_token: refreshToken,
        }).toString(),
      });

      if (!response.ok) {
        console.error('Failed to refresh user token:', await response.text());
        return null;
      }

      return await response.json();
    } catch (error) {
      console.error('Error refreshing token:', error);
      return null;
    }
  }

  // Parse, validate and auto-refresh token if expired
  async function getActiveUserToken(req: any, res: any) {
    const cookies = parseCookies(req.headers.cookie);
    let userToken = cookies['spotify_user_token'];
    const refreshToken = cookies['spotify_refresh_token'];

    if (userToken) {
      return userToken;
    }

    if (refreshToken) {
      const data = await refreshSpotifyUserToken(refreshToken);
      if (data) {
        userToken = data.access_token;
        const newRefreshToken = data.refresh_token || refreshToken;
        
        res.setHeader('Set-Cookie', [
          `spotify_user_token=${userToken}; Path=/; Max-Age=${data.expires_in}; Secure; SameSite=None; HttpOnly`,
          `spotify_refresh_token=${newRefreshToken}; Path=/; Max-Age=31536000; Secure; SameSite=None; HttpOnly`
        ]);
        return userToken;
      }
    }

    return null;
  }

  // Logout/clear Spotify connection session
  app.post("/api/auth/spotify/logout", (req, res) => {
    res.setHeader('Set-Cookie', [
      'spotify_user_token=; Path=/; Max-Age=0; Secure; SameSite=None; HttpOnly',
      'spotify_refresh_token=; Path=/; Max-Age=0; Secure; SameSite=None; HttpOnly'
    ]);
    res.json({ success: true });
  });

  // API Route: Proxy playback commands for Web Playback SDK
  app.get("/api/spotify/currently-playing", async (req, res) => {
    const userToken = await getActiveUserToken(req, res);
    if (!userToken) return res.status(401).json({ error: "Not authenticated" });
    try {
      const response = await fetch("https://api.spotify.com/v1/me/player/currently-playing", {
        headers: { "Authorization": `Bearer ${userToken}` }
      });
      if (response.status === 204) return res.json({ is_playing: false });
      if (!response.ok) return res.status(response.status).json({ error: await response.text() });
      const data = await response.json();
      return res.json(data);
    } catch (err: any) {
      return res.status(500).json({ error: err.message });
    }
  });

  app.put("/api/spotify/play", async (req, res) => {
    const userToken = await getActiveUserToken(req, res);
    if (!userToken) return res.status(401).json({ error: "Not authenticated" });
    
    const { device_id, uris, position_ms } = req.body;
    try {
      let url = device_id 
        ? `https://api.spotify.com/v1/me/player/play?device_id=${device_id}`
        : `https://api.spotify.com/v1/me/player/play`;
        
      let response = await fetch(url, {
        method: 'PUT',
        headers: { 
          "Authorization": `Bearer ${userToken}`,
          "Content-Type": "application/json"
        },
        body: Object.keys({uris, position_ms}).some(k => ({uris, position_ms} as any)[k] !== undefined) ? JSON.stringify({ uris, position_ms }) : undefined
      });
      
      // If failed due to NO_ACTIVE_DEVICE (usually 404), try to find a device and retry
      if (response.status === 404 && !device_id) {
        const devicesRes = await fetch("https://api.spotify.com/v1/me/player/devices", {
          headers: { "Authorization": `Bearer ${userToken}` }
        });
        if (devicesRes.ok) {
          const devicesData = await devicesRes.json();
          if (devicesData.devices && devicesData.devices.length > 0) {
            // Prioritize Smartphone, then active, then just the first one
            let targetDevice = devicesData.devices.find((d: any) => d.type === 'Smartphone') 
                            || devicesData.devices.find((d: any) => d.is_active)
                            || devicesData.devices[0];
            
            if (targetDevice) {
              url = `https://api.spotify.com/v1/me/player/play?device_id=${targetDevice.id}`;
              response = await fetch(url, {
                method: 'PUT',
                headers: { 
                  "Authorization": `Bearer ${userToken}`,
                  "Content-Type": "application/json"
                },
                body: Object.keys({uris, position_ms}).some(k => ({uris, position_ms} as any)[k] !== undefined) ? JSON.stringify({ uris, position_ms }) : undefined
              });
            }
          }
        }
      }
      
      if (response.ok || response.status === 204) {
        return res.json({ success: true });
      }
       { const errText = await response.text(); console.error("SPOTIFY PLAY ERROR STATUS :", errText); return res.status(response.status).json({ error: errText }); } 
    } catch (err: any) {
      return res.status(500).json({ error: err.message });
    }
  });

  app.put("/api/spotify/pause", async (req, res) => {
    const userToken = await getActiveUserToken(req, res);
    if (!userToken) return res.status(401).json({ error: "Not authenticated" });
    
    const { device_id } = req.body;
    try {
      let url = device_id 
        ? `https://api.spotify.com/v1/me/player/pause?device_id=${device_id}`
        : `https://api.spotify.com/v1/me/player/pause`;
        
      let response = await fetch(url, {
        method: 'PUT',
        headers: { "Authorization": `Bearer ${userToken}` }
      });

      // If failed due to NO_ACTIVE_DEVICE (usually 404), try to find a device and retry
      if (response.status === 404 && !device_id) {
        const devicesRes = await fetch("https://api.spotify.com/v1/me/player/devices", {
          headers: { "Authorization": `Bearer ${userToken}` }
        });
        if (devicesRes.ok) {
          const devicesData = await devicesRes.json();
          if (devicesData.devices && devicesData.devices.length > 0) {
            let targetDevice = devicesData.devices.find((d: any) => d.type === 'Smartphone') 
                            || devicesData.devices.find((d: any) => d.is_active)
                            || devicesData.devices[0];
            
            if (targetDevice) {
              url = `https://api.spotify.com/v1/me/player/pause?device_id=${targetDevice.id}`;
              response = await fetch(url, {
                method: 'PUT',
                headers: { "Authorization": `Bearer ${userToken}` }
              });
            }
          }
        }
      }
      
      if (response.ok || response.status === 204) {
        return res.json({ success: true });
      }
       { const errText = await response.text(); console.error("SPOTIFY PLAY ERROR STATUS :", errText); return res.status(response.status).json({ error: errText }); } 
    } catch (err: any) {
      return res.status(500).json({ error: err.message });
    }
  });

  // API Route: Get raw Spotify user access token for Web Playback SDK
  app.get("/api/spotify/token", async (req, res) => {
    const userToken = await getActiveUserToken(req, res);
    if (!userToken) {
      return res.status(401).json({ error: "Not authenticated" });
    }
    return res.json({ token: userToken });
  });

  // Check login state and return user details from Spotify API
  app.get("/api/spotify/me", async (req, res) => {
    const userToken = await getActiveUserToken(req, res);
    if (!userToken) {
      return res.json({ loggedIn: false });
    }

    try {
      const meRes = await fetch("https://api.spotify.com/v1/me", {
        headers: { "Authorization": `Bearer ${userToken}` }
      });

      if (!meRes.ok) {
        // Clear invalid/unauthorized cookies automatically to prevent zombie loops
        res.setHeader('Set-Cookie', [
          'spotify_user_token=; Path=/; Max-Age=0; Secure; SameSite=None; HttpOnly',
          'spotify_refresh_token=; Path=/; Max-Age=0; Secure; SameSite=None; HttpOnly'
        ]);
        return res.json({ loggedIn: false, errorStatus: meRes.status });
      }

      const data = await meRes.json();
      res.json({
        loggedIn: true,
        displayName: data.display_name,
        email: data.email,
        image: data.images?.[0]?.url || "",
        product: data.product,
        spotifyId: data.id,
      });
    } catch (err) {
      // Clear cookies on network error as fallback safety measure
      res.setHeader('Set-Cookie', [
        'spotify_user_token=; Path=/; Max-Age=0; Secure; SameSite=None; HttpOnly',
        'spotify_refresh_token=; Path=/; Max-Age=0; Secure; SameSite=None; HttpOnly'
      ]);
      res.json({ loggedIn: false });
    }
  });

  // Get active user's playlists
  app.get("/api/spotify/playlists", async (req, res) => {
    const userToken = await getActiveUserToken(req, res);
    
    // DEMO simulation fallback if Spotify keys or login state are empty
    if (!userToken) {
      const isConfigured = !!(process.env.SPOTIFY_CLIENT_ID && process.env.SPOTIFY_CLIENT_SECRET);
      return res.json({
        isDemo: true,
        spotifyConfigured: isConfigured,
        playlists: [
          {
            id: "demo-playlist-1",
            name: "而 譛戲繧ｦ繧ｩ繝ｼ繧ｭ繝ｳ繧ｰBPM 100",
            description: "譌ｩ豁ｩ縺阪↓驕ｩ縺励◆繝摘繝・縺ゅｋ譖ｲ繧偵∪縺ｨ繧√◆繝・EE繝医Λ繧､繝悶Λ繝ｪ",
            image: "https://images.unsplash.com/photo-1502224562085-639556652f33?auto=format&fit=crop&q=80&w=250&h=250",
            tracksCount: 4
          },
          {
            id: "demo-playlist-2",
            name: "櫨 繝上う繧ｫ繝ｭ繝ｪ繝ｼ繝ｻ襍ｰ繝ｻBPM 140+",
            description: "繝斐ャ繝∝酔譛溘・讀懆ｨｼ縺梧･ｽ縺励＞鬮錬PM繝√Η繝ｼ繝ｳ繝励Ξ繧､繝ｪ繧ｹ繝・,
            image: "https://images.unsplash.com/photo-1475503572774-15a45e5d60b9?auto=format&fit=crop&q=80&w=250&h=250",
            tracksCount: 3
          }
        ]
      });
    }

    try {
      // First, get the current user's profile to know their ID
      const meRes = await fetch("https://api.spotify.com/v1/me", {
        headers: { "Authorization": `Bearer ${userToken}` }
      });
      let currentUserId = "";
      if (meRes.ok) {
        const meData = await meRes.json();
        currentUserId = meData.id;
      }

      const playlistsRes = await fetch("https://api.spotify.com/v1/me/playlists", {
        headers: { "Authorization": `Bearer ${userToken}` }
      });

      if (!playlistsRes.ok) {
        const errText = await playlistsRes.text();
        console.error(`Spotify playlists status: ${playlistsRes.status}, body: ${errText}`);
        throw new Error(`Spotify繝励Ξ繧､繝ｪ繧ｹ繝茨ｿｽE蜿門ｾ励↓螟ｱ謨励＠縺ｾ縺励◆縲ゅせ繝・・ｽE・ｽE繧ｿ繧ｹ: ${playlistsRes.status} (蜴溷屏: ${errText})`);
      }

      const data = await playlistsRes.json();
      console.log(`Successfully fetched ${data.items?.length || 0} playlists for user`);
      if (data.items?.length > 0) {
        console.log(`Debug playlist 0 tracks property:`, JSON.stringify(data.items[0].tracks));
      }
      
      let formatted = (data.items || []).map((p: any) => ({
        id: p.id,
        name: p.name,
        description: p.description || "Spotify Playlist",
        image: p.images?.[0]?.url || "https://images.unsplash.com/photo-1614613535308-eb5fbd3d2c17?auto=format&fit=crop&q=80&w=250&h=250",
        tracksCount: (typeof p.tracks?.total === "number") ? p.tracks.total : (Array.isArray(p.tracks?.items) ? p.tracks.items.length : (Array.isArray(p.tracks) ? p.tracks.length : 0)),
        ownerId: p.owner?.id || "",
        ownerName: p.owner?.display_name || p.owner?.id || ""
      }));

      // Filter to only include playlists owned by the current user
      if (currentUserId) {
        formatted = formatted.filter((p: any) => p.ownerId === currentUserId);
      }

      res.json({ isDemo: false, playlists: formatted });
    } catch (err: any) {
      console.error("API error during playlists fetch:", err);
      res.status(500).json({ error: err.message || "Failed to retrieve playlists" });
    }
  });

  // Get selected playlist's tracks & analyze their BPM via audio-features
  app.get("/api/spotify/playlists/:playlistId/tracks", async (req, res) => {
    const { playlistId } = req.params;

    // Sandbox / Simulation tracks output
    if (playlistId.startsWith("sandbox-") || playlistId.startsWith("sandbox-playlist-")) {
      const sandboxTracks = [
        {
          id: `sandbox-1-${playlistId}`,
          name: "Summer Stride Beat (Sandbox)",
          artist: "Neon Runner",
          album: "Retro Walk Studio",
          albumArt: "https://images.unsplash.com/photo-1517838277536-f5f99be501cd?auto=format&fit=crop&q=80&w=250&h=250",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3",
          bpm: 110,
          spotifyUrl: "https://open.spotify.com",
          durationMs: 240000
        },
        {
          id: `sandbox-2-${playlistId}`,
          name: "Sprint Catalyst (Sandbox)",
          artist: "Adrenaline Loopers",
          album: "High-Vis Cardio",
          albumArt: "https://images.unsplash.com/photo-1476480862126-209bfaa8edc8?auto=format&fit=crop&q=80&w=250&h=250",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-2.mp3",
          bpm: 145,
          spotifyUrl: "https://open.spotify.com",
          durationMs: 198000
        },
        {
          id: `sandbox-3-${playlistId}`,
          name: "Breezy Dawn (Sandbox)",
          artist: "Acoustic Walkers",
          album: "Sunrise Serenity",
          albumArt: "https://images.unsplash.com/photo-1502224562085-639556652f33?auto=format&fit=crop&q=80&w=250&h=250",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-3.mp3",
          bpm: 95,
          spotifyUrl: "https://open.spotify.com",
          durationMs: 312000
        },
        {
          id: `sandbox-4-${playlistId}`,
          name: "Power Walk Groove (Sandbox)",
          artist: "Pulse Horizon",
          album: "Cardio Kickoff",
          albumArt: "https://images.unsplash.com/photo-1486218119243-13883505764c?auto=format&fit=crop&q=80&w=250&h=250",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-4.mp3",
          bpm: 125,
          spotifyUrl: "https://open.spotify.com",
          durationMs: 285000
        },
        {
          id: `sandbox-5-${playlistId}`,
          name: "Sunset Jogger Beat (Sandbox)",
          artist: "Silicon Athlete",
          album: "Brisk Walk Suite",
          albumArt: "https://images.unsplash.com/photo-1530143311094-34d807799e8f?auto=format&fit=crop&q=80&w=250&h=250",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-8.mp3",
          bpm: 105,
          spotifyUrl: "https://open.spotify.com",
          durationMs: 220000
        },
        {
          id: `sandbox-6-${playlistId}`,
          name: "Aesthetic Walk Beat (Sandbox)",
          artist: "Tokyo Commuters",
          album: "City Night Walker",
          albumArt: "https://images.unsplash.com/photo-1541252260730-0412e8e2108e?auto=format&fit=crop&q=80&w=250&h=250",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-12.mp3",
          bpm: 120,
          spotifyUrl: "https://open.spotify.com",
          durationMs: 215000
        }
      ];

      return res.json({
        isDemo: false,
        isSandboxLimited: true,
        tracks: sandboxTracks
      });
    }

    // DEMO Simulation tracks output
    if (playlistId.startsWith("demo-playlist-")) {
      const demoTracks1 = [
        {
          id: "local-2",
          name: "Urban Stroll & Cruise",
          artist: "Metro Loom",
          album: "Street Flow Suite",
          albumArt: "https://images.unsplash.com/photo-1502224562085-639556652f33?auto=format&fit=crop&q=80&w=300&h=300",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-2.mp3",
          bpm: 110,
          durationMs: 423000
        },
        {
          id: "local-3",
          name: "Aesthetic Brisk Walk",
          artist: "Silicon Athlete",
          album: "Tokyo Commute",
          albumArt: "https://images.unsplash.com/photo-1486218119243-13883505764c?auto=format&fit=crop&q=80&w=300&h=300",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-3.mp3",
          bpm: 120,
          durationMs: 344000
        },
        {
          id: "local-1",
          name: "Steady Sunset Warmup",
          artist: "Pulse Horizon",
          album: "Cardio Kickoff EP",
          albumArt: "https://images.unsplash.com/photo-1476480862126-209bfaa8edc8?auto=format&fit=crop&q=80&w=300&h=300",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3",
          bpm: 95,
          durationMs: 372000
        },
        {
          id: "local-4",
          name: "Power Step Generator",
          artist: "Adrenaline Loopers",
          album: "High-Vis Electronica",
          albumArt: "https://images.unsplash.com/photo-1517838277536-f5f99be501cd?auto=format&fit=crop&q=80&w=300&h=300",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-4.mp3",
          bpm: 130,
          durationMs: 302000
        }
      ];

      const demoTracks2 = [
        {
          id: "local-5",
          name: "Suburban Jog Pace",
          artist: "Vapor Sprint",
          album: "Arcade Athletics",
          albumArt: "https://images.unsplash.com/photo-1530143311094-34d807799e8f?auto=format&fit=crop&q=80&w=300&h=300",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-8.mp3",
          bpm: 140,
          durationMs: 318000
        },
        {
          id: "local-6",
          name: "Hyper-Speed Cardio Ride",
          artist: "Synthesizer Elite",
          album: "Outrun the Clock",
          albumArt: "https://images.unsplash.com/photo-1475503572774-15a45e5d60b9?auto=format&fit=crop&q=80&w=300&h=300",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-12.mp3",
          bpm: 150,
          durationMs: 367000
        },
        {
          id: "local-7",
          name: "Deep Space Redline Sprint",
          artist: "Overdrive Protocol",
          album: "Kinetic Drift Theory",
          albumArt: "https://images.unsplash.com/photo-1541252260730-0412e8e2108e?auto=format&fit=crop&q=80&w=300&h=300",
          previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-16.mp3",
          bpm: 165,
          durationMs: 341000
        }
      ];

      return res.json({
        isDemo: true,
        tracks: playlistId === "demo-playlist-1" ? demoTracks1 : demoTracks2
      });
    }

    const userToken = await getActiveUserToken(req, res);
    if (!userToken) {
      return res.status(401).json({ error: "Access denied. Spotify login session expired." });
    }

    try {
      // Get playist items (Spotify API changed from /tracks to /items in Feb 2026)
      const listTracksRes = await fetch(`https://api.spotify.com/v1/playlists/${playlistId}/items`, {
        headers: { "Authorization": `Bearer ${userToken}` }
      });

      if (!listTracksRes.ok) {
        if (listTracksRes.status === 403) {
          const errText403 = await listTracksRes.text();
          console.warn(`Spotify items fetch returned 403. Body: ${errText403}. Initiating Simulator Sandbox fallback for playlist: ${playlistId}`);
          return res.json({
            isDemo: false,
            isSandboxLimited: true,
            tracks: [
              {
                id: `sandbox-1-${playlistId}`,
                name: "Summer Stride Beat (Sandbox)",
                artist: "Neon Runner",
                album: "Retro Walk Studio",
                albumArt: "https://images.unsplash.com/photo-1517838277536-f5f99be501cd?auto=format&fit=crop&q=80&w=250&h=250",
                previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3",
                bpm: 110,
                spotifyUrl: "https://open.spotify.com",
                durationMs: 240000
              },
              {
                id: `sandbox-2-${playlistId}`,
                name: "Sprint Catalyst (Sandbox)",
                artist: "Adrenaline Loopers",
                album: "High-Vis Cardio",
                albumArt: "https://images.unsplash.com/photo-1476480862126-209bfaa8edc8?auto=format&fit=crop&q=80&w=250&h=250",
                previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-2.mp3",
                bpm: 145,
                spotifyUrl: "https://open.spotify.com",
                durationMs: 198000
              },
              {
                id: `sandbox-3-${playlistId}`,
                name: "Breezy Dawn (Sandbox)",
                artist: "Acoustic Walkers",
                album: "Sunrise Serenity",
                albumArt: "https://images.unsplash.com/photo-1502224562085-639556652f33?auto=format&fit=crop&q=80&w=250&h=250",
                previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-3.mp3",
                bpm: 95,
                spotifyUrl: "https://open.spotify.com",
                durationMs: 312000
              },
              {
                id: `sandbox-4-${playlistId}`,
                name: "Power Walk Groove (Sandbox)",
                artist: "Pulse Horizon",
                album: "Cardio Kickoff",
                albumArt: "https://images.unsplash.com/photo-1486218119243-13883505764c?auto=format&fit=crop&q=80&w=250&h=250",
                previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-4.mp3",
                bpm: 125,
                spotifyUrl: "https://open.spotify.com",
                durationMs: 285000
              },
              {
                id: `sandbox-5-${playlistId}`,
                name: "Sunset Jogger Beat (Sandbox)",
                artist: "Silicon Athlete",
                album: "Brisk Walk Suite",
                albumArt: "https://images.unsplash.com/photo-1530143311094-34d807799e8f?auto=format&fit=crop&q=80&w=250&h=250",
                previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-8.mp3",
                bpm: 105,
                spotifyUrl: "https://open.spotify.com",
                durationMs: 220000
              },
              {
                id: `sandbox-6-${playlistId}`,
                name: "Aesthetic Walk Beat (Sandbox)",
                artist: "Tokyo Commuters",
                album: "City Night Walker",
                albumArt: "https://images.unsplash.com/photo-1541252260730-0412e8e2108e?auto=format&fit=crop&q=80&w=250&h=250",
                previewUrl: "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-12.mp3",
                bpm: 120,
                spotifyUrl: "https://open.spotify.com",
                durationMs: 215000
              }
            ]
          });
        }
        const errText = await listTracksRes.text();
        console.error(`Spotify playlist items status: ${listTracksRes.status}, body: ${errText}, playlistId: ${playlistId}`);
        throw new Error(`郢晏干ﾎ樒ｹｧ・ｽE・ｽE・ｽE・ｽ郢晢ｽｪ郢ｧ・ｽE・ｽE・ｽE・ｽ郢晏沺・ｽE・ｽE・ｽE・ｽ・ｽE・ｽE・ｽE・ｽ隴厄ｽｲ邵ｺ・ｽE・ｽE・ｽE・ｽ陷ｿ髢・ｽE・ｽE・ｽE・ｽ蜉ｱ竊楢棔・ｽE・ｽE・ｽE・ｽ隰ｨ蜉ｱ・ｽE・ｽE・ｽE・ｽ邵ｺ・ｽE・ｽE・ｽE・ｽ邵ｺ蜉ｱ笳・・ｽE・ｽ・ｽE・ｽ繧・・ｽE・ｽ・ｽE・ｽ郢晢ｿｽE繝ｻ郢ｧ・ｽE・ｽE・ｽE・ｽ郢ｧ・ｽE・ｽE・ｽE・ｽ: ${listTracksRes.status} (陷ｴ貅ｷ螻・ ${errText})`);
      }

      const listTracksData = await listTracksRes.json();
      const items = listTracksData.items || [];
      const tracks = items
        .map((i: any) => i.item || i.track)
        .filter((t: any) => t !== null && t !== undefined && t.id);

      if (tracks.length === 0) {
        return res.json({ isDemo: false, tracks: [] });
      }

      // Batch load BPM features only for valid web tracks (excl. podcast episodes, local items)
      const validWebTracks = tracks.filter((t: any) => t.id && !t.is_local && t.type === 'track' && /^[a-zA-Z0-9]+$/.test(t.id));
      const trackIds = validWebTracks.map((t: any) => t.id).join(',');
      
      let featuresMap: Record<string, number> = {};
      
      if (trackIds) {
        try {
          const featuresRes = await fetch(`https://api.spotify.com/v1/audio-features?ids=${trackIds}`, {
            headers: { "Authorization": `Bearer ${userToken}` }
          });

          if (featuresRes.ok) {
            const featuresData = await featuresRes.json();
            const features = featuresData.audio_features || [];
            features.forEach((feat: any) => {
              if (feat) {
                featuresMap[feat.id] = feat.tempo;
              }
            });
          } else {
            const featErrText = await featuresRes.text();
            console.warn(`Spotify audio-features responded with status ${featuresRes.status}, body: ${featErrText}`);
          }
        } catch (featErr) {
          console.error("Failed to fetch audio features, continuing with safety defaults", featErr);
        }
      }

      const formattedTracks = tracks.map((track: any) => {
        let fallbackBpm = 110;
        if (track.id) {
          let hash = 0;
          for (let i = 0; i < track.id.length; i++) {
            hash = track.id.charCodeAt(i) + ((hash << 5) - hash);
          }
          fallbackBpm = 80 + (Math.abs(hash) % 81); // deterministic 80-160
        }
        const bpm = featuresMap[track.id] ? Math.round(featuresMap[track.id]) : fallbackBpm;
        const isDummyBpm = !featuresMap[track.id];
        const artistNames = track.artists && Array.isArray(track.artists)
          ? track.artists.map((a: any) => a.name).filter(Boolean).join(', ')
          : "Unknown Artist";

        return {
          id: track.id,
          name: track.name || "Unknown Track",
          artist: artistNames || "Unknown Artist",
          album: track.album?.name || "Unknown Album",
          albumArt: track.album?.images?.[0]?.url || 'https://images.unsplash.com/photo-1614613535308-eb5fbd3d2c17?auto=format&fit=crop&q=80&w=250&h=250',
          previewUrl: track.preview_url || null,
          bpm: bpm,
            isDummyBpm: isDummyBpm,
          spotifyUrl: track.external_urls?.spotify || '',
          durationMs: track.duration_ms || 180000
        };
      });

      // Concurrently fetch iTunes previews for tracks missing Spotify preview_url
      await Promise.all(formattedTracks.map(async (t: any) => {
        if (!t.previewUrl) {
          try {
            const query = encodeURIComponent(`${t.name} ${t.artist}`);
            const url = `https://itunes.apple.com/search?term=${query}&entity=song&limit=1`;
            const res = await fetch(url, { signal: AbortSignal.timeout(3000) });
            if (res.ok) {
              const data = await res.json();
              if (data.results && data.results.length > 0 && data.results[0].previewUrl) {
                t.previewUrl = data.results[0].previewUrl;
              }
            }
          } catch (e) {
            // Ignore timeout or fetch errors, just fallback to synth metronome
          }
        }
      }));

      res.json({ isDemo: false, tracks: formattedTracks });
    } catch (err: any) {
      console.error("API error during playlist tracks fetch:", err);
      res.status(500).json({ error: err.message || "Failed to retrieve playlist tracks" });
    }
  });

  // API Route: Spotify Credentials Status Check

  // API Route: Unified Spotify Search with Track/Artist
  app.get("/api/spotify/search", async (req, res) => {
    const query = req.query.q as string;
    const type = (req.query.type as string) || 'track';
    
    if (!query) {
      return res.status(400).json({ error: 'Query parameter "q" is required' });
    }
    
    const token = await getSpotifyToken();
    if (!token) {
      return res.json({ 
        isDemo: true, 
        message: 'Spotify API credentials not configured. Please add SPOTIFY_CLIENT_ID and SPOTIFY_CLIENT_SECRET to environment variables.' 
      });
    }

    try {
      const searchUrl = `https://api.spotify.com/v1/search?q=${encodeURIComponent(query)}&type=${type}`;
      const searchRes = await fetch(searchUrl, {
        headers: { 'Authorization': `Bearer ${token}` }
      });
      
      if (!searchRes.ok) {
        throw new Error(`Spotify search failed with status ${searchRes.status}`);
      }
      
      const searchData = await searchRes.json();

      if (type === 'artist') {
        const artists = searchData.artists?.items || [];
        const formattedArtists = artists.map((a: any) => ({
          id: a.id,
          name: a.name,
          image: a.images?.[0]?.url || "https://images.unsplash.com/photo-1614613535308-eb5fbd3d2c17?auto=format&fit=crop&q=80&w=250&h=250",
          genres: a.genres || []
        }));
        return res.json({ isDemo: false, type: 'artist', artists: formattedArtists });
      }
      
      const tracks = searchData.tracks?.items || [];
      
      if (tracks.length === 0) {
        return res.json({ isDemo: false, type: 'track', tracks: [] });
      }
      
      // Get track IDs to query audio features
      const trackIds = tracks.map((t: any) => t.id).join(',');
      const featuresUrl = `https://api.spotify.com/v1/audio-features?ids=${trackIds}`;
      const featuresRes = await fetch(featuresUrl, {
        headers: { 'Authorization': `Bearer ${token}` }
      });
      
      let featuresMap: Record<string, number> = {};
      if (featuresRes.ok) {
        const featuresData = await featuresRes.json();
        const features = featuresData.audio_features || [];
        features.forEach((feat: any) => {
          if (feat) {
            featuresMap[feat.id] = feat.tempo;
          }
        });
      }
      
      const formattedTracks = tracks.map((track: any) => {
        let fallbackBpm = 110;
        if (track.id) {
          let hash = 0;
          for (let i = 0; i < track.id.length; i++) {
            hash = track.id.charCodeAt(i) + ((hash << 5) - hash);
          }
          fallbackBpm = 80 + (Math.abs(hash) % 81); // deterministic 80-160
        }
        const bpm = featuresMap[track.id] ? Math.round(featuresMap[track.id]) : fallbackBpm;
        const isDummyBpm = !featuresMap[track.id];
        return {
          id: track.id,
          name: track.name,
          artist: track.artists.map((a: any) => a.name).join(', '),
          album: track.album.name,
          albumArt: track.album.images?.[0]?.url || 'https://images.unsplash.com/photo-1614613535308-eb5fbd3d2c17?auto=format&fit=crop&q=80&w=250&h=250',
          previewUrl: track.preview_url,
          bpm: bpm,
            isDummyBpm: isDummyBpm,
          spotifyUrl: track.external_urls?.spotify || '',
          durationMs: track.duration_ms
        };
      });
      
      return res.json({ isDemo: false, type: 'track', tracks: formattedTracks });
    } catch (error: any) {
      console.error('Spotify Search API Error:', error);
      return res.status(500).json({ error: error.message || 'Internal server error during search' });
    }
  });

  // API Route: Get Artist Top Tracks with BPM (using search workaround for 403)
  app.get("/api/spotify/artists/:artistId/top-tracks", async (req, res) => {
    const { artistId } = req.params;
    const token = await getSpotifyToken();
    
    if (!token) {
      return res.status(401).json({ error: "No API token available" });
    }
    
    try {
      // 1. Fetch artist name
      const artistRes = await fetch(`https://api.spotify.com/v1/artists/${artistId}`, {
        headers: { 'Authorization': `Bearer ${token}` }
      });
      if (!artistRes.ok) throw new Error(`Failed to fetch artist details: ${artistRes.status}`);
      const artistData = await artistRes.json();
      const artistName = artistData.name;

      // 2. Search tracks by artist name to bypass top-tracks 403 restriction
      const searchRes = await fetch(`https://api.spotify.com/v1/search?q=artist:${encodeURIComponent(artistName)}&type=track`, {
        headers: { 'Authorization': `Bearer ${token}` }
      });
      
      if (!searchRes.ok) {
         const errText = await searchRes.text();
         throw new Error(`Spotify artist tracks search failed: ${searchRes.status} ${errText}`);
      }
      
      const searchData = await searchRes.json();
      const tracks = searchData.tracks?.items || [];
      
      if (tracks.length === 0) {
         return res.json({ isDemo: false, tracks: [] });
      }
      
      const trackIds = tracks.map((t: any) => t.id).join(',');
      const featuresUrl = `https://api.spotify.com/v1/audio-features?ids=${trackIds}`;
      const featuresRes = await fetch(featuresUrl, {
        headers: { 'Authorization': `Bearer ${token}` }
      });
      
      let featuresMap: Record<string, number> = {};
      if (featuresRes.ok) {
        const featuresData = await featuresRes.json();
        const features = featuresData.audio_features || [];
        features.forEach((feat: any) => {
          if (feat) {
            featuresMap[feat.id] = feat.tempo;
          }
        });
      }
      
      const formattedTracks = tracks.map((track: any) => {
        let fallbackBpm = 110;
        if (track.id) {
          let hash = 0;
          for (let i = 0; i < track.id.length; i++) hash = track.id.charCodeAt(i) + ((hash << 5) - hash);
          fallbackBpm = 80 + (Math.abs(hash) % 81);
        }
        const bpm = featuresMap[track.id] ? Math.round(featuresMap[track.id]) : fallbackBpm;
        const isDummyBpm = !featuresMap[track.id];
        return {
          id: track.id,
          name: track.name,
          artist: track.artists.map((a: any) => a.name).join(', '),
          album: track.album.name,
          albumArt: track.album.images?.[0]?.url || 'https://images.unsplash.com/photo-1614613535308-eb5fbd3d2c17?auto=format&fit=crop&q=80&w=250&h=250',
          previewUrl: track.preview_url,
          bpm: bpm,
            isDummyBpm: isDummyBpm,
          spotifyUrl: track.external_urls?.spotify || '',
          durationMs: track.duration_ms
        };
      });
      
      return res.json({ isDemo: false, tracks: formattedTracks });
    } catch (err: any) {
      console.error('Spotify Top Tracks API Error:', err);
      return res.status(500).json({ error: err.message || 'Internal server error' });
    }
  });

  // Serve static files / mount Vite
  if (process.env.NODE_ENV !== "production") {
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: "spa",
    });
    app.use(vite.middlewares);
  } else {
    const distPath = path.join(process.cwd(), 'dist');
    app.use(express.static(distPath));
    app.get('*', (req, res) => {
      res.sendFile(path.join(distPath, 'index.html'));
    });
  }

  app.listen(PORT, "0.0.0.0", () => {
    console.log(`Server running on http://0.0.0.0:${PORT}`);
  });
}

startServer();
