package com.eddyizm.tempus.requests;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.LazyHeaders;
import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.FragmentRequestBinding;
import com.eddyizm.tempus.databinding.ItemRequestQueueBinding;
import com.eddyizm.tempus.databinding.ItemRequestResultBinding;
import com.eddyizm.tempus.ui.activity.MainActivity;
import com.google.android.material.color.MaterialColors;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Search MusicBrainz through a Lidseeker server, request albums or songs, and follow the queue. */
public class RequestFragment extends Fragment {
    /** Optional argument: a search term to fill in and run when the view is created (e.g. from library search). */
    public static final String ARG_QUERY = "request_query";
    private static final long QUEUE_REFRESH_MS = 10_000;
    /** Album resolutions of Deezer rows for the session, per Deezer artist + album (no second search). */
    private static final Map<String, AlbumResolver.Outcome> RESOLVED = new ConcurrentHashMap<>();

    private FragmentRequestBinding bind;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ResultAdapter results = new ResultAdapter();
    private final QueueAdapter queue = new QueueAdapter();

    private String lastTerm = "";
    private String artistName;          // non-null while showing one artist's albums
    private volatile int searchGeneration;  // drops responses and pending retries of superseded searches
    private boolean queueLoading;
    private boolean searchLoading;      // a search or artist load is running
    private Runnable lastLoad;          // re-runs the last search or artist open (RETRY)
    private boolean rerunOnReturn;      // the last load was stopped by leaving the search tab or view
    private CharSequence searchStatus;  // search tab status line, kept apart from the queue tab
    private boolean searchRetryVisible;
    private int resolving;              // album resolutions running (REQUEST on Deezer song rows)
    private boolean candidatesOpen;     // showing album candidates for a Deezer row with no exact match
    private List<RequestModels.SearchResult> songRows;  // the song list kept while candidates show
    private CharSequence songStatus;
    private boolean songRetry;

    private final Runnable queueTick = new Runnable() {
        @Override
        public void run() {
            if (bind != null && isQueueTab()) loadQueue(false);
            main.postDelayed(this, QUEUE_REFRESH_MS);
        }
    };

    private final OnBackPressedCallback backToSearch = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            closeArtist();
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        bind = FragmentRequestBinding.inflate(inflater, container, false);
        return bind.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), backToSearch);

        bind.resultsList.setLayoutManager(new LinearLayoutManager(requireContext()));
        bind.resultsList.setAdapter(results);
        bind.queueList.setLayoutManager(new LinearLayoutManager(requireContext()));
        bind.queueList.setAdapter(queue);

        bind.requestServerButton.setOnClickListener(v -> {
            if (bind.connectPanel.getVisibility() == View.VISIBLE && RequestsConfig.isConnected()) showMain();
            else showConnect();
        });
        bind.connectButton.setOnClickListener(v -> connect());
        bind.disconnectButton.setOnClickListener(v -> {
            RequestsConfig.clear();
            RequestsUi.syncTab(getActivity());
            cancelLoad();
            rerunOnReturn = false;
            setSearchStatus(null, false);
            results.set(new ArrayList<>());
            queue.set(new ArrayList<>());
            showConnect();
        });

        bind.tabGroup.addOnButtonCheckedListener((group, id, checked) -> {
            if (checked) showTab(id == R.id.tab_queue);
        });
        String savedSource = RequestsConfig.getSearchSource();
        bind.sourceGroup.check("audiobooks".equals(savedSource) ? R.id.source_audiobooks : R.id.source_music);
        String savedType = RequestsConfig.getSearchType();
        bind.typeGroup.check("track".equals(savedType) ? R.id.type_song
                : "album".equals(savedType) ? R.id.type_album : R.id.type_artist);
        String savedAudiobookType = RequestsConfig.getAudiobookSearchType();
        bind.abTypeGroup.check("author".equals(savedAudiobookType) ? R.id.type_author : R.id.type_book);
        applySourceUi();
        bind.sourceGroup.addOnButtonCheckedListener((group, id, checked) -> {
            if (!checked) return;
            boolean audiobooks = id == R.id.source_audiobooks;
            RequestsConfig.setSearchSource(audiobooks ? "audiobooks" : "music");
            applySourceUi();
            closeArtist(false);
            if (!lastTerm.isEmpty()) {
                search(lastTerm);
            } else {
                results.set(new ArrayList<>());
                setSearchStatus(null, false);
            }
        });
        bind.typeGroup.addOnButtonCheckedListener((group, id, checked) -> {
            if (checked) RequestsConfig.setSearchType(selectedType());
            if (checked && !isAudiobookMode() && !lastTerm.isEmpty()) {
                closeArtist(false);
                search(lastTerm);
            }
        });
        bind.abTypeGroup.addOnButtonCheckedListener((group, id, checked) -> {
            if (checked) RequestsConfig.setAudiobookSearchType(selectedAudiobookType());
            if (checked && isAudiobookMode() && !lastTerm.isEmpty()) {
                closeArtist(false);
                search(lastTerm);
            }
        });
        bind.searchInput.setOnEditorActionListener((v, actionId, event) -> {
            boolean enterKey = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            // consume the key-up too, or TextView sends the search action again (two searches per key press)
            if (enterKey && event.getAction() != KeyEvent.ACTION_DOWN) return true;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enterKey) {
                String term = String.valueOf(bind.searchInput.getText()).trim();
                if (!term.isEmpty()) {
                    hideKeyboard();
                    closeArtist(false);
                    search(term);
                }
                return true;
            }
            return false;
        });
        bind.backButton.setOnClickListener(v -> closeArtist());
        bind.requestRetry.setOnClickListener(v -> {
            if (lastLoad != null) lastLoad.run();
        });

        String handoff = takeQueryArgument();
        if (handoff != null) rerunOnReturn = false;   // the hand-off search replaces a stopped one
        if (RequestsConfig.isConnected()) showMain();
        else showConnect();
        if (handoff != null) runQuery(handoff);
    }

    /** Reads ARG_QUERY once; the argument is removed so a recreated view doesn't repeat it. */
    @Nullable
    private String takeQueryArgument() {
        Bundle args = getArguments();
        String term = args != null ? args.getString(ARG_QUERY) : null;
        if (term == null) return null;
        args.remove(ARG_QUERY);
        term = term.trim();
        return term.isEmpty() || !RequestsConfig.isConnected() ? null : term;
    }

    /** Runs a hand-off query as an artist search in the music source. */
    private void runQuery(String term) {
        bind.tabGroup.check(R.id.tab_search);
        // Artist is the fast lookup (album search can take 20+ s); clear lastTerm so the type switch doesn't search too
        lastTerm = "";
        closeArtist(false);
        bind.sourceGroup.check(R.id.source_music);
        bind.typeGroup.check(R.id.type_artist);
        bind.searchInput.setText(term);
        bind.searchInput.setSelection(term.length());
        search(term);
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getActivity() instanceof MainActivity) {
            MainActivity activity = (MainActivity) getActivity();
            activity.toggleBottomNavigationBarVisibilityOnOrientationChange();
            activity.setBottomSheetVisibility(true);
        }
        main.postDelayed(queueTick, QUEUE_REFRESH_MS);
    }

    @Override
    public void onStop() {
        main.removeCallbacks(queueTick);
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        if (searchLoading) rerunOnReturn = true;
        cancelLoad();
        super.onDestroyView();
        bind = null;
    }

    @Override
    public void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    // ---- connect -------------------------------------------------------------------------

    private void showConnect() {
        bind.connectPanel.setVisibility(View.VISIBLE);
        bind.mainPanel.setVisibility(View.GONE);
        boolean connected = RequestsConfig.isConnected();
        bind.disconnectButton.setVisibility(connected ? View.VISIBLE : View.GONE);
        bind.requestServerButton.setVisibility(connected ? View.VISIBLE : View.GONE);
        if (connected) {
            bind.connectUrl.setText(RequestsConfig.getUrl());
            bind.connectUsername.setText(RequestsConfig.getUsername());
            bind.connectStatus.setText(statusLine());
        } else {
            bind.connectStatus.setText(R.string.requests_not_connected);
        }
    }

    private String statusLine() {
        String host = Uri.parse(RequestsConfig.getUrl()).getHost();
        return getString(R.string.requests_connected_as, RequestsConfig.getUsername(), host);
    }

    private void connect() {
        String url = RequestsConfig.normalizeUrl(String.valueOf(bind.connectUrl.getText()));
        String user = String.valueOf(bind.connectUsername.getText()).trim();
        String pass = String.valueOf(bind.connectPassword.getText());
        if (url.isEmpty() || user.isEmpty() || pass.isEmpty()) {
            bind.connectStatus.setText(R.string.requests_not_connected);
            return;
        }
        hideKeyboard();
        bind.connectButton.setEnabled(false);
        io.execute(() -> {
            String error = null;
            try {
                String token = LidseekerApi.login(url, user, pass);
                RequestsConfig.save(url, user, pass, token);
            } catch (IOException | RuntimeException e) {
                error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            String finalError = error;
            main.post(() -> {
                if (bind == null) return;
                bind.connectButton.setEnabled(true);
                if (finalError != null) {
                    bind.connectStatus.setText(finalError);
                    return;
                }
                bind.connectPassword.setText(null);
                RequestsUi.syncTab(getActivity());
                showMain();
            });
        });
    }

    // ---- tabs ----------------------------------------------------------------------------

    private void showMain() {
        bind.connectPanel.setVisibility(View.GONE);
        bind.mainPanel.setVisibility(View.VISIBLE);
        bind.requestServerButton.setVisibility(View.VISIBLE);
        showTab(isQueueTab());
    }

    private boolean isQueueTab() {
        return bind.mainPanel.getVisibility() == View.VISIBLE
                && bind.tabGroup.getCheckedButtonId() == R.id.tab_queue;
    }

    private void showTab(boolean queueTab) {
        bind.searchPanel.setVisibility(queueTab ? View.GONE : View.VISIBLE);
        bind.resultsList.setVisibility(queueTab ? View.GONE : View.VISIBLE);
        bind.queueList.setVisibility(queueTab ? View.VISIBLE : View.GONE);
        bind.statusText.setVisibility(View.GONE);
        bind.requestRetry.setVisibility(View.GONE);
        backToSearch.setEnabled(!queueTab && (artistName != null || candidatesOpen));
        if (queueTab) {
            if (searchLoading) {
                // leaving the search tab stops a running search and its retries; it runs again on return
                cancelLoad();
                rerunOnReturn = true;
            }
            loadQueue(true);
        } else if (rerunOnReturn && lastLoad != null) {
            rerunOnReturn = false;
            lastLoad.run();
        } else {
            rerunOnReturn = false;
            bind.loading.setVisibility(searchLoading ? View.VISIBLE : View.INVISIBLE);
            applySearchStatus();
        }
    }

    // ---- search --------------------------------------------------------------------------

    private boolean isAudiobookMode() {
        return bind != null && bind.sourceGroup.getCheckedButtonId() == R.id.source_audiobooks;
    }

    private String selectedType() {
        int id = bind.typeGroup.getCheckedButtonId();
        if (id == R.id.type_artist) return "artist";
        if (id == R.id.type_song) return "track";
        return "album";
    }

    private String selectedAudiobookType() {
        return bind.abTypeGroup.getCheckedButtonId() == R.id.type_author ? "author" : "book";
    }

    /** Swaps the Music (artist/album/song) and Audiobooks (book/author) controls and the search hint. */
    private void applySourceUi() {
        boolean audiobooks = isAudiobookMode();
        bind.typeGroup.setVisibility(audiobooks ? View.GONE : View.VISIBLE);
        bind.abTypeGroup.setVisibility(audiobooks ? View.VISIBLE : View.GONE);
        bind.searchLayout.setHint(getString(audiobooks ? R.string.requests_search_hint_audiobooks
                : R.string.requests_search_hint));
    }

    private void search(String term) {
        lastTerm = term;
        if (isAudiobookMode()) {
            // Bindery audiobook search through the gate's /dion/audiobooks routes (no retries, one call)
            String kind = selectedAudiobookType();
            load(single(kind, () -> LidseekerApi.searchAudiobooks(term, kind)), () -> search(term));
            return;
        }
        String type = selectedType();
        if ("track".equals(type)) {
            // the gate's Deezer search first (one call); else exact artist + title, then the plain term with
            // retries, rows ranked (SongSearch, the MusicBrainz path)
            String server = RequestsConfig.getUrl();
            load((sleeper, listener, cancelled) -> SongSources.run(term, server, LidseekerApi::gateSongSearch,
                    path -> server + path,
                    () -> SongSearch.run(term, t -> LidseekerApi.search(t, type), sleeper, listener, cancelled),
                    cancelled), () -> search(term));
        } else {
            load(single(type, () -> LidseekerApi.search(term, type)), () -> search(term));
        }
    }

    /** Artist and album searches and artist pages: the server's list as is (no retries for these types). */
    private static Runner single(String type, SongSearchRetry.Call<RequestModels.SearchResult> call) {
        return (sleeper, listener, cancelled) -> new SongSources.Result(new SongSearch.Result(
                SongSearchRetry.run(type, call, sleeper, listener, cancelled), true, 0), false, 0);
    }

    /** A search or artist load, run on the io pool with the fragment's sleeper, attempt lines and cancel check. */
    private interface Runner {
        SongSources.Result run(SongSearchRetry.Sleeper sleeper, SongSearchRetry.Listener listener,
                               SongSearchRetry.Cancelled cancelled);
    }

    /** Audiobooks are requested one book at a time, so an author row searches for that author's books. */
    private void openAuthor(RequestModels.SearchResult author) {
        lastTerm = "";   // so the type switch below doesn't search the old term too
        bind.abTypeGroup.check(R.id.type_book);
        bind.searchInput.setText(author.title);
        bind.searchInput.setSelection(bind.searchInput.length());
        search(author.title);
    }

    private void openArtist(RequestModels.SearchResult artist) {
        artistName = artist.title;
        bind.backTitle.setText(artist.title);
        bind.backRow.setVisibility(View.VISIBLE);
        backToSearch.setEnabled(true);
        load(single("artist_albums", () -> LidseekerApi.artistAlbums(artist.foreignId)), () -> openArtist(artist));
    }

    private void closeArtist() {
        closeArtist(true);
    }

    /**
     * Leaves the artist page; {@code reload} re-runs the last search (false when the caller searches anyway).
     * Leaving the candidates page shows the kept song list again, with no new search.
     */
    private void closeArtist(boolean reload) {
        if (candidatesOpen) {
            candidatesOpen = false;
            bind.backRow.setVisibility(View.GONE);
            backToSearch.setEnabled(false);
            List<RequestModels.SearchResult> rows = songRows;
            songRows = null;
            if (reload && rows != null) {
                results.set(rows);
                setSearchStatus(songStatus, songRetry);
            }
            return;
        }
        if (artistName == null) return;
        artistName = null;
        bind.backRow.setVisibility(View.GONE);
        backToSearch.setEnabled(false);
        if (reload && !lastTerm.isEmpty()) search(lastTerm);
    }

    /** Stops the running search or artist load: its result, attempt lines and retries are dropped. */
    private void cancelLoad() {
        searchGeneration++;
        searchLoading = false;
        updateLoading();
    }

    /**
     * Runs a search or artist load. Song searches try exact artist + title, then retry empty plain searches
     * (SongSearch, SongSearchRetry); a newer load, a type switch, the queue tab or a destroyed view cancels
     * the pending attempts.
     */
    private void load(Runner runner, Runnable again) {
        int generation = ++searchGeneration;
        lastLoad = again;
        rerunOnReturn = false;
        searchLoading = true;
        bind.loading.setVisibility(View.VISIBLE);
        setSearchStatus(null, false);
        results.set(new ArrayList<>());
        SongSearchRetry.Cancelled cancelled = () -> generation != searchGeneration;
        SongSearchRetry.Sleeper sleeper = millis -> {
            long end = System.currentTimeMillis() + millis;
            while (!cancelled.get() && System.currentTimeMillis() < end) Thread.sleep(100);
        };
        SongSearchRetry.Listener attempts = (attempt, max) -> main.post(() -> {
            if (bind == null || generation != searchGeneration) return;
            setSearchStatus(getString(R.string.requests_song_attempt, attempt, max), false);
        });
        boolean songSearch = !isAudiobookMode() && "track".equals(selectedType()) && artistName == null;
        io.execute(() -> {
            SongSources.Result sourced = runner.run(sleeper, attempts, cancelled);
            SongSearch.Result result = sourced.search;
            SongSearchRetry.Outcome<RequestModels.SearchResult> outcome = result.outcome;
            // the MusicBrainz path of a song search says so; Deezer rows have no source line
            boolean musicBrainz = songSearch && !sourced.deezer;
            main.post(() -> {
                if (bind == null || generation != searchGeneration) return;
                String source = musicBrainz ? getString(R.string.requests_source_musicbrainz) : null;
                searchLoading = false;
                updateLoading();
                switch (outcome.kind) {
                    case RESULTS:
                        // song rows with no exact artist + title match: say how to get one
                        setSearchStatus(lines(result.exact ? null : getString(R.string.requests_song_no_exact),
                                source), false);
                        results.set(outcome.items);
                        bind.resultsList.scrollToPosition(0);
                        break;
                    case EMPTY:
                        if (outcome.attempts > 1) {
                            setSearchStatus(getString(R.string.requests_song_no_results, outcome.attempts)
                                    + "\n" + getString(R.string.requests_song_source), true);
                        } else {
                            setSearchStatus(lines(getString(R.string.requests_no_results), source), false);
                        }
                        break;
                    case ERROR:
                        Exception e = outcome.error;
                        String message = e != null && e.getMessage() != null ? e.getMessage()
                                : (e != null ? e.getClass().getSimpleName() : "Error");
                        setSearchStatus(lines(message, source), true);
                        break;
                    default:
                        break;
                }
            });
        });
    }

    private void request(RequestModels.SearchResult item) {
        io.execute(() -> {
            String error = null;
            RequestModels.Request created = null;
            try {
                created = "book".equals(item.type)
                        ? LidseekerApi.requestAudiobook(item)
                        : LidseekerApi.request(item);
            } catch (IOException | RuntimeException e) {
                error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            String finalError = error;
            RequestModels.Request finalCreated = created;
            main.post(() -> {
                Context context = getContext();
                if (context == null) return;
                if (finalError != null) {
                    item.requested = false;
                    results.notifyDataSetChanged();
                    Toast.makeText(context, finalError, Toast.LENGTH_LONG).show();
                    return;
                }
                String album = finalCreated != null && finalCreated.title != null ? finalCreated.title
                        : (item.albumTitle != null ? item.albumTitle : item.title);
                results.markRequested(item);
                Toast.makeText(context, getString(R.string.requests_requested_album, album), Toast.LENGTH_SHORT).show();
            });
        });
    }

    // ---- REQUEST on a Deezer song row (B37) ---------------------------------------------

    private static String albumKey(RequestModels.SearchResult item) {
        return item.deezerArtistId + "|" + item.deezerAlbumId + "|" + item.artist + "|" + item.albumTitle;
    }

    /** Finds the row's album on the request server, then requests it, marks it, or offers candidates. */
    private void resolveAlbum(RequestModels.SearchResult item) {
        String key = albumKey(item);
        int generation = searchGeneration;
        AlbumResolver.Outcome cached = RESOLVED.get(key);
        if (cached != null) {
            applyResolution(item, key, cached, generation);
            return;
        }
        results.setMatching(key, true);
        resolving++;
        updateLoading();
        io.execute(() -> {
            AlbumResolver.Outcome outcome = AlbumResolver.resolve(item.artist, item.albumTitle,
                    term -> LidseekerApi.search(term, "album"));
            if (outcome.kind != AlbumResolver.Kind.ERROR) RESOLVED.put(key, outcome);
            main.post(() -> {
                resolving--;
                results.setMatching(key, false);
                if (bind == null) return;
                updateLoading();
                applyResolution(item, key, outcome, generation);
            });
        });
    }

    private void applyResolution(RequestModels.SearchResult item, String key, AlbumResolver.Outcome outcome,
                                 int generation) {
        Context context = getContext();
        if (context == null) return;
        AlbumResolver.Kind kind = outcome.match != null ? outcome.current() : outcome.kind;
        switch (kind) {
            case IN_LIBRARY:
                results.markAlbum(key, true);
                Toast.makeText(context, getString(R.string.requests_in_library_album, outcome.match.title),
                        Toast.LENGTH_SHORT).show();
                break;
            case REQUESTED:
                results.markAlbum(key, false);
                break;
            case REQUEST:
                results.markAlbum(key, false);   // lock the rows while the call runs
                requestMatch(outcome.match, key);
                break;
            case CANDIDATES:
                // only while that song list is still on screen
                if (generation == searchGeneration && !candidatesOpen && artistName == null && results.contains(item)) {
                    openCandidates(item, outcome.candidates);
                }
                break;
            case ERROR:
            default:
                Exception e = outcome.error;
                String message = e != null && e.getMessage() != null ? e.getMessage()
                        : (e != null ? e.getClass().getSimpleName() : "Error");
                Toast.makeText(context, message, Toast.LENGTH_LONG).show();
                break;
        }
    }

    /** Requests a resolved album (type album, the same call as the Album tab). */
    private void requestMatch(RequestModels.SearchResult album, String key) {
        io.execute(() -> {
            String error = null;
            RequestModels.Request created = null;
            try {
                created = LidseekerApi.request(album);
            } catch (IOException | RuntimeException e) {
                error = e.getMessage();
            }
            String finalError = error;
            RequestModels.Request finalCreated = created;
            main.post(() -> {
                if (finalError == null) album.requested = true;
                else results.unmarkAlbum(key);
                Context context = getContext();
                if (context == null) return;
                if (finalError != null) {
                    Toast.makeText(context, finalError, Toast.LENGTH_LONG).show();
                    return;
                }
                String title = finalCreated != null && finalCreated.title != null ? finalCreated.title : album.title;
                Toast.makeText(context, getString(R.string.requests_requested_album, title), Toast.LENGTH_SHORT).show();
            });
        });
    }

    /** Album rows to pick from, built like the artist page; Back shows the song list again. */
    private void openCandidates(RequestModels.SearchResult song, List<RequestModels.SearchResult> candidates) {
        songRows = results.items;
        songStatus = searchStatus;
        songRetry = searchRetryVisible;
        candidatesOpen = true;
        bind.backTitle.setText(join(song.artist, song.albumTitle));
        bind.backRow.setVisibility(View.VISIBLE);
        backToSearch.setEnabled(true);
        setSearchStatus(lines(getString(R.string.requests_album_no_exact),
                candidates.isEmpty() ? getString(R.string.requests_no_results) : null), false);
        results.set(new ArrayList<>(candidates));
        bind.resultsList.scrollToPosition(0);
    }

    // ---- queue ---------------------------------------------------------------------------

    private void loadQueue(boolean showSpinner) {
        if (queueLoading || !RequestsConfig.isConnected()) return;
        queueLoading = true;
        if (showSpinner && queue.getItemCount() == 0) bind.loading.setVisibility(View.VISIBLE);
        io.execute(() -> {
            List<RequestModels.Request> music = null;
            List<RequestModels.Request> audiobooks = null;
            String musicError = null;
            String audiobookError = null;
            try {
                music = LidseekerApi.requests();
            } catch (IOException | RuntimeException e) {
                musicError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            try {
                audiobooks = LidseekerApi.audiobookRequests();
            } catch (IOException | RuntimeException e) {
                audiobookError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            List<RequestModels.Request> finalMusic = music;
            List<RequestModels.Request> finalAudiobooks = audiobooks;
            String finalMusicError = musicError;
            String finalAudiobookError = audiobookError;
            main.post(() -> {
                queueLoading = false;
                if (bind == null || !isQueueTab()) return;
                bind.loading.setVisibility(View.INVISIBLE);
                if (finalMusic == null && finalAudiobooks == null) {
                    setStatus(finalMusicError != null ? finalMusicError : finalAudiobookError);
                    return;
                }
                // Both servers' rows carry createdAt, so the merged queue is newest first across both.
                queue.set(RequestQueue.merge(finalMusic, finalAudiobooks));
                String partialError = finalMusicError != null ? finalMusicError : finalAudiobookError;
                if (partialError != null) setStatus(partialError);
                else if (queue.getItemCount() == 0) setStatus(getString(R.string.requests_queue_empty));
                else bind.statusText.setVisibility(View.GONE);
            });
        });
    }

    private void queueAction(RequestModels.Request item, boolean remove) {
        io.execute(() -> {
            String error = null;
            try {
                if (item.isAudiobook()) {
                    // Audiobooks have no retry; only their pending requests can be withdrawn (gate + Bindery).
                    if (remove) LidseekerApi.withdrawAudiobook(item.id);
                } else if (remove) {
                    LidseekerApi.remove(item.id);
                } else {
                    LidseekerApi.retry(item.id);
                }
            } catch (IOException | RuntimeException e) {
                error = e.getMessage();
            }
            String finalError = error;
            main.post(() -> {
                if (getContext() == null) return;
                if (finalError != null) Toast.makeText(getContext(), finalError, Toast.LENGTH_LONG).show();
                loadQueue(false);
            });
        });
    }

    // ---- helpers -------------------------------------------------------------------------

    private void setStatus(String text) {
        bind.statusText.setText(text);
        bind.statusText.setVisibility(View.VISIBLE);
    }

    /** Sets the search tab's status line and RETRY; shown only while the search tab is visible. */
    private void setSearchStatus(@Nullable CharSequence text, boolean retry) {
        searchStatus = text;
        searchRetryVisible = retry;
        if (bind != null && !isQueueTab()) applySearchStatus();
    }

    private void applySearchStatus() {
        bind.statusText.setText(searchStatus);
        bind.statusText.setVisibility(TextUtils.isEmpty(searchStatus) ? View.GONE : View.VISIBLE);
        bind.requestRetry.setVisibility(searchRetryVisible ? View.VISIBLE : View.GONE);
    }

    /** The progress bar runs while a search, an artist load or an album resolution is running. */
    private void updateLoading() {
        if (bind == null || isQueueTab()) return;
        bind.loading.setVisibility(searchLoading || resolving > 0 ? View.VISIBLE : View.INVISIBLE);
    }

    /** Non-empty lines joined by newlines; null when there are none. */
    @Nullable
    private static String lines(String... parts) {
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (TextUtils.isEmpty(part)) continue;
            if (out.length() > 0) out.append('\n');
            out.append(part);
        }
        return out.length() > 0 ? out.toString() : null;
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && getView() != null) imm.hideSoftInputFromWindow(getView().getWindowToken(), 0);
    }

    private void loadCover(android.widget.ImageView view, @Nullable String url) {
        if (TextUtils.isEmpty(url)) {
            Glide.with(this).clear(view);
            view.setImageDrawable(null);
        } else if (url.contains("/dion/cover/") && LidseekerApi.token() != null) {
            // gate covers need the request server login, like the song search itself
            GlideUrl authed = new GlideUrl(url, new LazyHeaders.Builder()
                    .addHeader("Authorization", "Bearer " + LidseekerApi.token()).build());
            Glide.with(this).load(authed).centerCrop().into(view);
        } else {
            Glide.with(this).load(url).centerCrop().into(view);
        }
    }

    private static String join(String... parts) {
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (TextUtils.isEmpty(part)) continue;
            if (out.length() > 0) out.append(" · ");
            out.append(part);
        }
        return out.toString();
    }

    // ---- adapters ------------------------------------------------------------------------

    private class ResultAdapter extends RecyclerView.Adapter<ResultAdapter.Holder> {
        private List<RequestModels.SearchResult> items = new ArrayList<>();

        void set(List<RequestModels.SearchResult> next) {
            items = next;
            notifyDataSetChanged();
        }

        /** A song request brings in its album, so every row for that album is now requested. */
        void markRequested(RequestModels.SearchResult item) {
            String album = "track".equals(item.type) ? item.albumForeignId : item.foreignId;
            for (RequestModels.SearchResult r : items) {
                if (r == item || album != null && (album.equals(r.foreignId) || album.equals(r.albumForeignId))) {
                    r.requested = true;
                }
            }
            notifyDataSetChanged();
        }

        boolean contains(RequestModels.SearchResult item) {
            return items.contains(item);
        }

        /** Deezer rows of one album: MATCHING while it is resolved. */
        void setMatching(String key, boolean matching) {
            for (RequestModels.SearchResult r : items) {
                if (r.deezer && key.equals(albumKey(r))) r.matching = matching;
            }
            notifyDataSetChanged();
        }

        /** Deezer rows of one album: IN LIBRARY ({@code inLibrary}) or REQUESTED. */
        void markAlbum(String key, boolean inLibrary) {
            for (RequestModels.SearchResult r : items) {
                if (!r.deezer || !key.equals(albumKey(r))) continue;
                if (inLibrary) r.inLibrary = true;
                else r.requested = true;
            }
            notifyDataSetChanged();
        }

        /** A failed request: REQUEST comes back on that album's rows. */
        void unmarkAlbum(String key) {
            for (RequestModels.SearchResult r : items) {
                if (r.deezer && key.equals(albumKey(r))) r.requested = false;
            }
            notifyDataSetChanged();
        }

        class Holder extends RecyclerView.ViewHolder {
            final ItemRequestResultBinding b;

            Holder(ItemRequestResultBinding b) {
                super(b.getRoot());
                this.b = b;
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(ItemRequestResultBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            RequestModels.SearchResult item = items.get(position);
            boolean artist = "artist".equals(item.type);
            boolean track = "track".equals(item.type);
            boolean book = "book".equals(item.type);
            boolean audiobookAuthor = "author".equals(item.type);

            h.b.resultTitle.setText(item.title);
            String year = item.year != null ? String.valueOf(item.year) : null;
            if (artist) {
                h.b.resultSubtitle.setText(getString(R.string.requests_type_artist));
            } else if (audiobookAuthor) {
                h.b.resultSubtitle.setText(R.string.requests_type_author);
            } else if (track) {
                String album = item.albumTitle != null ? getString(R.string.requests_song_album, item.albumTitle) : null;
                h.b.resultSubtitle.setText(join(item.artist, album));
            } else if (book) {
                h.b.resultSubtitle.setText(join(item.artist, year));
            } else {
                h.b.resultSubtitle.setText(join(item.albumType, year, artistName == null ? item.artist : null));
            }
            loadCover(h.b.resultCover, item.imageUrl);

            int muted = MaterialColors.getColor(h.b.getRoot(), com.google.android.material.R.attr.colorOnSurfaceVariant);
            int accent = MaterialColors.getColor(h.b.getRoot(), androidx.appcompat.R.attr.colorPrimary);
            boolean canRequest = !artist && !audiobookAuthor && !item.inLibrary && !item.requested && !item.matching
                    && (!track || item.deezer || item.albumForeignId != null);
            h.b.resultRequest.setVisibility(canRequest ? View.VISIBLE : View.GONE);
            if (item.matching) {
                h.b.resultTag.setText(R.string.requests_tag_matching);
                h.b.resultTag.setTextColor(muted);
                h.b.resultTag.setVisibility(View.VISIBLE);
            } else if (item.inLibrary) {
                h.b.resultTag.setText(R.string.requests_tag_in_library);
                h.b.resultTag.setTextColor(muted);
                h.b.resultTag.setVisibility(View.VISIBLE);
            } else if (item.requested) {
                h.b.resultTag.setText(R.string.requests_tag_requested);
                h.b.resultTag.setTextColor(accent);
                h.b.resultTag.setVisibility(View.VISIBLE);
            } else {
                h.b.resultTag.setVisibility(View.GONE);
            }

            h.b.resultRequest.setOnClickListener(v -> {
                if (item.deezer) {
                    // the row names Deezer's album: find it on the request server first, never request blindly
                    resolveAlbum(item);
                    return;
                }
                item.requested = true;   // lock the button while the call runs
                notifyItemChanged(h.getBindingAdapterPosition());
                request(item);
            });
            h.b.getRoot().setOnClickListener(artist ? v -> openArtist(item)
                    : audiobookAuthor ? v -> openAuthor(item) : null);
            h.b.getRoot().setClickable(artist || audiobookAuthor);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.Holder> {
        private List<RequestModels.Request> items = new ArrayList<>();

        void set(List<RequestModels.Request> next) {
            items = next;
            notifyDataSetChanged();
        }

        class Holder extends RecyclerView.ViewHolder {
            final ItemRequestQueueBinding b;

            Holder(ItemRequestQueueBinding b) {
                super(b.getRoot());
                this.b = b;
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(ItemRequestQueueBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            RequestModels.Request item = items.get(position);
            RequestModels.Pipeline p = item.pipeline;
            boolean audiobook = item.isAudiobook();
            h.b.queueTitle.setText(item.title);
            String kind = audiobook
                    ? getString("author".equals(item.type) ? R.string.requests_type_author : R.string.requests_type_audiobook)
                    : item.editionLabel;
            h.b.queueArtist.setText(join(item.artist, kind));
            loadCover(h.b.queueCover, item.imageUrl);

            boolean failed = "failed".equals(item.status) || "error".equals(item.status) || (p != null && p.failed);
            boolean stuck = p != null && p.stuck;
            String stage = failed ? "failed" : (p != null && p.stage != null ? p.stage : item.status);
            boolean available = "available".equals(stage);
            boolean pending = !failed && !available && !stuck && "pending".equals(stage);
            int percent = p != null ? (int) Math.round(p.percent) : (available ? 100 : 0);
            // Lidseeker's percent counts tracks already imported into the library, not download progress,
            // so show it as "n/m in library" and keep the bar moving while nothing has landed yet.
            // Author requests from Bindery report books imported / total in the same way.
            String inLibrary = null;
            if (p != null && !available) {
                if (p.booksTotal > 0) inLibrary = getString(R.string.requests_books_imported, p.booksImported, p.booksTotal);
                else if (p.trackCount > 0) inLibrary = getString(R.string.requests_tracks_in_library, p.trackFiles, p.trackCount);
            }
            h.b.queueStage.setText(join(stage.toUpperCase(Locale.ROOT), stuck ? "STUCK" : null, inLibrary));
            int accent = MaterialColors.getColor(h.b.getRoot(), androidx.appcompat.R.attr.colorPrimary);
            int muted = MaterialColors.getColor(h.b.getRoot(), com.google.android.material.R.attr.colorOnSurfaceVariant);
            int error = MaterialColors.getColor(h.b.getRoot(), androidx.appcompat.R.attr.colorError);
            h.b.queueStage.setTextColor(failed ? error : (available ? muted : accent));
            // Pending waits its turn (no moving bar); searching/an uncounted import is indeterminate;
            // a known percent (audiobook download) is determinate.
            boolean working = !failed && !available && !stuck && !pending && (p == null || p.trackFiles == 0);
            if (working != h.b.queueProgress.isIndeterminate()) {
                h.b.queueProgress.setVisibility(View.INVISIBLE);   // indeterminate can only change while hidden
                h.b.queueProgress.setIndeterminate(working);
                h.b.queueProgress.setVisibility(View.VISIBLE);
            }
            if (!working) h.b.queueProgress.setProgressCompat(failed || pending ? 0 : percent, false);
            String detail = failed && item.failureReason != null ? item.failureReason
                    : (available || p == null ? null : p.detail);
            h.b.queueDetail.setText(detail);
            h.b.queueDetail.setVisibility(TextUtils.isEmpty(detail) ? View.GONE : View.VISIBLE);

            // Lidseeker requests retry on the server; audiobook requests only withdraw while still pending.
            h.b.queueRetry.setVisibility(!audiobook && (failed || stuck) ? View.VISIBLE : View.GONE);
            h.b.queueRetry.setOnClickListener(v -> queueAction(item, false));
            boolean withdraw = audiobook && "pending".equalsIgnoreCase(item.status);
            if (audiobook && !withdraw) {
                h.b.getRoot().setOnLongClickListener(null);
                h.b.getRoot().setLongClickable(false);
            } else {
                h.b.getRoot().setLongClickable(true);
                h.b.getRoot().setOnLongClickListener(v -> {
                    PopupMenu menu = new PopupMenu(v.getContext(), v);
                    menu.getMenu().add(withdraw ? R.string.requests_button_withdraw : R.string.requests_button_remove);
                    menu.setOnMenuItemClickListener(m -> {
                        queueAction(item, true);
                        return true;
                    });
                    menu.show();
                    return true;
                });
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}
