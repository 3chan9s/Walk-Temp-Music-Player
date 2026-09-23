// Walk Tempo Music Player - Demo Logic (Phase 1 & 2)
document.addEventListener('DOMContentLoaded', () => {
    console.log("Walk Tempo Music Player JS Initialized");

    // --- Demo Audio Setup ---
    const audio = new Audio('https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3');
    audio.loop = true;
    audio.preservesPitch = true;

    if (audio.mozPreservesPitch !== undefined) {
        audio.mozPreservesPitch = true;
    }

    // --- UI Elements ---
    const playButton = document.querySelector('button[title="再生"]');
    const prevButton = document.querySelector('button[title="前の曲"]');
    const nextButton = document.querySelector('button[title="次の曲"]');
    const volumeSlider = document.querySelector('input[type="range"][max="1"]');
    
    // Toggle Button (The "PITCH LOCK" / "SYNC ON" button)
    const modeToggleBtn = Array.from(document.querySelectorAll('button')).find(btn => btn.textContent.includes('SYNC ON') || btn.textContent.includes('PITCH LOCK') || btn.textContent.includes('MODE'));
    
    // Telemetry Elements
    const syncTelemetry = document.getElementById('sync-telemetry');
    const spmTelemetry = syncTelemetry ? syncTelemetry.children[0].querySelector('.text-sm') : null;
    const bpmTelemetry = syncTelemetry ? syncTelemetry.children[1].querySelector('.text-sm') : null;
    const rateTelemetry = syncTelemetry ? syncTelemetry.children[2].querySelector('.text-sm') : null;
    
    const nowPlayingText = document.querySelector('h4.truncate.text-base');

    // State
    let currentSPM = 120;
    let songBPM = 120;
    let isPlaying = false;
    let isDynamicSpeedMode = true; // true = Stretch speed, false = Match song (1.0x)
    let spotifyFetchTimeout = null;

    if (modeToggleBtn) {
        modeToggleBtn.textContent = 'MODE: SPEED SYNC';
    }

    // --- Core Functions ---
    async function updatePace(newSPM) {
        currentSPM = Math.min(180, Math.max(60, Math.round(newSPM)));
        if (spmTelemetry) spmTelemetry.textContent = currentSPM;
        
        if (!isDynamicSpeedMode) {
            // MATCH TRACK MODE: Speed is strictly 1.0x. Song BPM matches user SPM.
            songBPM = currentSPM; 
            if (bpmTelemetry) bpmTelemetry.textContent = songBPM;
            if (nowPlayingText) nowPlayingText.textContent = `Searching Spotify... (${songBPM} BPM)`;
            
            // Restart audio to simulate loading a new track that matches the new BPM
            if (isPlaying) {
                audio.currentTime = Math.random() * 30; // Jump to random spot to simulate new song
            }
            
            // Debounce Spotify API calls
            if (spotifyFetchTimeout) clearTimeout(spotifyFetchTimeout);
            spotifyFetchTimeout = setTimeout(async () => {
                if (window.getRecommendationsByBPM && localStorage.getItem('spotify_access_token')) {
                    try {
                        const tracks = await window.getRecommendationsByBPM(songBPM);
                        if (tracks && tracks.length > 0) {
                            const track = tracks[0];
                            if (nowPlayingText) nowPlayingText.textContent = `${track.name} - ${track.artists[0].name}`;
                            // Optionally play the track if user has premium
                            // if (isPlaying) window.playSpotifyTrack(track.uri);
                        } else {
                            if (nowPlayingText) nowPlayingText.textContent = `No track found (${songBPM} BPM)`;
                        }
                    } catch (e) {
                        if (nowPlayingText) nowPlayingText.textContent = `Spotify Error (${songBPM} BPM)`;
                    }
                } else {
                    if (nowPlayingText) nowPlayingText.textContent = `Demo Track (${songBPM} BPM) - Login to Spotify`;
                }
            }, 800);
        }
        
        updateRate();
    }

    function updateRate() {
        if (isDynamicSpeedMode) {
            // DYNAMIC SPEED MODE: Stretch speed to match SPM
            const rate = currentSPM / songBPM;
            audio.playbackRate = rate;
            if (rateTelemetry) rateTelemetry.textContent = `${rate.toFixed(2)}x`;
        } else {
            // MATCH TRACK MODE: Speed is always 1.0x
            audio.playbackRate = 1.0;
            if (rateTelemetry) rateTelemetry.textContent = `1.00x`;
        }
        
        if (rateTelemetry) {
            rateTelemetry.classList.add('text-amber-400');
            setTimeout(() => rateTelemetry.classList.remove('text-amber-400'), 300);
        }
    }

    // --- Event Listeners ---
    if (playButton) {
        playButton.addEventListener('click', () => {
            if (isPlaying) {
                audio.pause();
                isPlaying = false;
                playButton.innerHTML = `<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" class="lucide lucide-play w-6 h-6 fill-current" aria-hidden="true"><path d="M5 5a2 2 0 0 1 3.008-1.728l11.997 6.998a2 2 0 0 1 .003 3.458l-12 7A2 2 0 0 1 5 19z"></path></svg>`;
            } else {
                audio.play();
                isPlaying = true;
                if (nowPlayingText) {
                    if (isDynamicSpeedMode) {
                        nowPlayingText.textContent = "Demo Track (Speed Sync)";
                    } else if (!localStorage.getItem('spotify_access_token')) {
                        nowPlayingText.textContent = `Demo Track (${songBPM} BPM)`;
                    }
                }
                playButton.innerHTML = `<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" class="lucide lucide-pause w-6 h-6 fill-current" aria-hidden="true"><rect width="4" height="16" x="6" y="4"></rect><rect width="4" height="16" x="14" y="4"></rect></svg>`;
            }
        });
    }
    
    // Toggle Event
    if (modeToggleBtn) {
        modeToggleBtn.addEventListener('click', () => {
            isDynamicSpeedMode = !isDynamicSpeedMode;
            
            if (isDynamicSpeedMode) {
                // Switching to Speed Sync Mode
                modeToggleBtn.textContent = 'MODE: SPEED SYNC';
                modeToggleBtn.classList.replace('bg-slate-700', 'bg-emerald-500/20');
                modeToggleBtn.classList.replace('text-slate-300', 'text-emerald-300');
                modeToggleBtn.classList.replace('border-slate-600', 'border-emerald-500/40');
                
                // Keep the same song, just stretch it
                if (nowPlayingText) nowPlayingText.textContent = "Demo Track (Speed Sync)";
            } else {
                // Switching to Track Match Mode
                modeToggleBtn.textContent = 'MODE: TRACK MATCH';
                modeToggleBtn.classList.replace('bg-emerald-500/20', 'bg-slate-700');
                modeToggleBtn.classList.replace('text-emerald-300', 'text-slate-300');
                modeToggleBtn.classList.replace('border-emerald-500/40', 'border-slate-600');
                
                // Immediately align song BPM to current SPM
                songBPM = currentSPM;
                if (bpmTelemetry) bpmTelemetry.textContent = songBPM;
                updatePace(currentSPM); // Re-trigger updatePace to trigger the Spotify fetch
            }
            updateRate();
        });
    }

    if (volumeSlider) {
        audio.volume = volumeSlider.value;
        volumeSlider.addEventListener('input', (e) => {
            audio.volume = e.target.value;
        });
    }
    
    document.addEventListener('keydown', (e) => {
        if (e.key === 'ArrowUp') {
            updatePace(currentSPM + 5);
        } else if (e.key === 'ArrowDown') {
            updatePace(currentSPM - 5);
        }
    });

    updatePace(currentSPM);
    console.log("Use Arrow Up/Down keys to simulate walking faster/slower!");
});
