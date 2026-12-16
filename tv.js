(function () {
  "use strict";

  var TMDB_API_KEY = "5a43b1e87a10078ffb8f8e43df5e546e";
  var TMDB_CACHE_KEY = "jj_tmdb_tv_cache_v2";
  var MOVIES_CACHE_KEY = "jj_tv_movies_cache_v2";

  function isTvEnvironment() {
    if (window.__JJ_LOCAL_TV__) return true;
    var ua = navigator.userAgent || "";
    return /JJTV/i.test(ua) || /[?&]tv=1/i.test(window.location.search);
  }

  if (!isTvEnvironment()) return;
  if (window.__JJ_TV_UI_LOADED) return;
  window.__JJ_TV_UI_LOADED = true;

  var tvAllItems = [];
  var tvCurrentSection = "home";
  var tvSelectedCategory = "all";
  var tvHeroItems = [];
  var tvHeroIndex = 0;
  var tvHeroTimer = null;
  var tvNoteRotateTimer = null;
  var tvClockTimer = null;
  var tvLastFocusedBeforeDetails = null;
  var tvLastFocusedBeforeEmbed = null;
  var tvLastFocusedBeforeExit = null;
  var tvTmdbMemoryCache = {};
  var tvIsLaunchingStream = false;
  var tvLastEnterMs = 0;

  try {
    localStorage.removeItem("jj_tmdb_tv_cache_v1");
    var savedTmdb = localStorage.getItem(TMDB_CACHE_KEY);
    if (savedTmdb) tvTmdbMemoryCache = JSON.parse(savedTmdb) || {};
  } catch (e) {}

  function saveTmdbCache() {
    try {
      localStorage.setItem(TMDB_CACHE_KEY, JSON.stringify(tvTmdbMemoryCache));
    } catch (e) {}
  }

  function esc(val) {
    return String(val == null ? "" : val).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }

  function formatTvClock() {
    try {
      var d = new Date();
      var hh = String(d.getHours()).padStart(2, "0");
      var mm = String(d.getMinutes()).padStart(2, "0");
      return hh + ":" + mm;
    } catch (e) {
      return "";
    }
  }

  function startTvClockUpdater() {
    if (tvClockTimer) clearInterval(tvClockTimer);
    tvClockTimer = setInterval(function () {
      var el = document.getElementById("jjTvClockVal");
      if (el) el.textContent = formatTvClock();
    }, 15000);
  }

  function showTvToast(msg) {
    var el = document.getElementById("jjTvToast");
    if (!el) {
      el = document.createElement("div");
      el.id = "jjTvToast";
      el.style.cssText =
        "position:fixed;bottom:34px;left:50%;transform:translateX(-50%);z-index:999998;" +
        "background:rgba(12,12,16,0.96);border:1.5px solid #e50914;color:#fff;" +
        "padding:12px 24px;border-radius:12px;font-size:15px;font-weight:800;" +
        "box-shadow:0 0 24px rgba(229,9,20,0.45),0 12px 32px rgba(0,0,0,0.9);" +
        "pointer-events:none;transition:opacity 0.2s ease;";
      document.body.appendChild(el);
    }
    el.textContent = msg;
    el.style.opacity = "1";
    clearTimeout(el._t);
    el._t = setTimeout(function () {
      el.style.opacity = "0";
    }, 2200);
  }

  // ---------- Stay / Exit Confirmation Dialog ----------
  function closeTvExitDialog() {
    var overlay = document.getElementById("jjTvExitOverlay");
    if (overlay) overlay.remove();
    if (tvLastFocusedBeforeExit && document.body.contains(tvLastFocusedBeforeExit)) {
      setTvFocus(tvLastFocusedBeforeExit);
    } else {
      var fallback = document.getElementById("jjHeroPlayBtn") || document.querySelector(".jj-tv-card");
      if (fallback) setTvFocus(fallback);
    }
  }

  function openTvExitDialog() {
    if (document.getElementById("jjTvExitOverlay")) return;
    tvLastFocusedBeforeExit = document.querySelector(".tv-focused") || document.activeElement;

    var host = document.getElementById("jjTvApp") || document.body;
    var overlay = document.createElement("div");
    overlay.id = "jjTvExitOverlay";
    overlay.style.cssText =
      "position:fixed;inset:0;z-index:999997;background:rgba(0,0,0,0.88);" +
      "display:flex;align-items:center;justify-content:center;padding:32px;";

    overlay.innerHTML =
      '<div style="width:100%;max-width:440px;background:#121217;border:2px solid rgba(229,9,20,0.7);border-radius:20px;padding:30px 26px;text-align:center;color:#f8fafc;box-shadow:0 24px 60px rgba(0,0,0,0.95);">' +
        '<div style="display:inline-block;background:#e50914;color:#fff;font-size:11px;font-weight:900;letter-spacing:1.4px;padding:4px 12px;border-radius:999px;margin-bottom:14px;">JJ MOVIES TV</div>' +
        '<h2 style="margin:0 0 10px;font-size:24px;font-weight:900;color:#fff;">Exit JJ Movies TV?</h2>' +
        '<p style="margin:0 0 24px;font-size:14.5px;line-height:1.5;color:#cbd5e1;">Do you want to stay or exit the app?</p>' +
        '<div style="display:flex;align-items:center;justify-content:center;gap:14px;">' +
          '<button type="button" id="jjTvExitStayBtn" class="jj-det-btn primary" style="min-width:140px;justify-content:center;">Stay</button>' +
          '<button type="button" id="jjTvExitConfirmBtn" class="jj-det-btn" style="min-width:140px;justify-content:center;">Exit</button>' +
        '</div>' +
      '</div>';

    host.appendChild(overlay);

    var stayBtn = document.getElementById("jjTvExitStayBtn");
    var exitBtn = document.getElementById("jjTvExitConfirmBtn");

    if (stayBtn) {
      stayBtn.addEventListener("click", closeTvExitDialog);
      setTvFocus(stayBtn);
    }
    if (exitBtn) {
      exitBtn.addEventListener("click", function () {
        if (window.AndroidTV && typeof window.AndroidTV.exitApp === "function") {
          window.AndroidTV.exitApp();
        } else if (window.AndroidVlc && typeof window.AndroidVlc.exitApp === "function") {
          window.AndroidVlc.exitApp();
        } else {
          window.close();
        }
      });
    }
  }

  // ---------- Offline Signal Bar & Fullscreen Retry Screen ----------
  function showTvOfflineScreen(isFullBlock) {
    var bar = document.getElementById("jjOfflineBar");
    if (!bar) {
      bar = document.createElement("div");
      bar.id = "jjOfflineBar";
      bar.style.cssText =
        "position:fixed;top:16px;right:28px;z-index:999996;background:#e50914;color:#fff;" +
        "font-size:13px;font-weight:800;padding:8px 18px;border-radius:999px;" +
        "box-shadow:0 8px 24px rgba(0,0,0,0.8);white-space:nowrap;";
      bar.textContent = "📡 Offline Mode — No Internet";
      document.body.appendChild(bar);
    }
    bar.style.display = "block";

    if (!isFullBlock) return;

    var screen = document.getElementById("jjTvOfflineScreen");
    if (!screen) {
      screen = document.createElement("div");
      screen.id = "jjTvOfflineScreen";
      screen.style.cssText =
        "position:fixed;inset:0;z-index:999994;background:#08080b;color:#fff;" +
        "display:flex;flex-direction:column;align-items:center;justify-content:center;" +
        "text-align:center;padding:36px;";
      screen.innerHTML =
        '<div style="font-size:64px;margin-bottom:14px;">📡</div>' +
        '<div style="display:inline-block;background:#e50914;color:#fff;font-size:11px;font-weight:900;letter-spacing:1.4px;padding:4px 12px;border-radius:999px;margin-bottom:12px;">JJ MOVIES TV</div>' +
        '<h2 style="margin:0 0 10px;font-size:28px;font-weight:900;">No Internet Connection</h2>' +
        '<p style="margin:0 0 26px;color:#a1a1aa;font-size:15px;max-width:440px;line-height:1.5;">' +
          'TV Wi-Fi / Internet check chesi Retry nokkandi. Movie details &amp; Dolby 5.1 streaming kosam internet avasaram.' +
        '</p>' +
        '<button type="button" id="jjTvOfflineRetryBtn" class="jj-det-btn primary" style="min-width:220px;">↻ Retry Connection</button>';
      document.body.appendChild(screen);

      var retryBtn = document.getElementById("jjTvOfflineRetryBtn");
      if (retryBtn) {
        retryBtn.addEventListener("click", function () {
          showTvToast("⚡ Checking connection...");
          loadTvCatalog();
          checkTvAppUpdates();
          loadTvLiveNotes();
        });
      }
    }
    screen.style.display = "flex";
    var btn = document.getElementById("jjTvOfflineRetryBtn");
    if (btn) setTvFocus(btn);
  }

  function hideTvOfflineScreen() {
    var bar = document.getElementById("jjOfflineBar");
    if (bar) bar.style.display = "none";
    var screen = document.getElementById("jjTvOfflineScreen");
    if (screen) screen.style.display = "none";
  }

  window.addEventListener("offline", function () {
    showTvOfflineScreen(tvAllItems.length === 0);
  });

  window.addEventListener("online", function () {
    hideTvOfflineScreen();
    loadTvCatalog();
    checkTvAppUpdates();
    loadTvLiveNotes();
  });

  // ---------- TV Admin Version Control & Maintenance ----------
  function getTvVersionCode() {
    try {
      if (window.AndroidTV && typeof window.AndroidTV.getAppVersionCode === "function") {
        var c = parseInt(window.AndroidTV.getAppVersionCode(), 10);
        if (!isNaN(c) && c > 0) return c;
      }
      if (window.AndroidVlc && typeof window.AndroidVlc.getAppVersionCode === "function") {
        var c2 = parseInt(window.AndroidVlc.getAppVersionCode(), 10);
        if (!isNaN(c2) && c2 > 0) return c2;
      }
    } catch (e) {}
    return 1;
  }

  function resolveUpdateUrl(raw) {
    var val = String(raw || "").trim();
    if (!val) return "";
    if (/^https?:\/\//i.test(val)) return val;
    if (val.indexOf("./") === 0 || val.indexOf("/") === 0) {
      return "https://jj-movies.pages.dev/" + val.replace(/^\.?\//, "");
    }
    return "https://" + val;
  }

  function showTvUpdateOverlay(cfg) {
    var appEl = document.getElementById("jjTvApp") || document.body;
    var old = document.getElementById("jjTvUpdateOverlay");
    if (old) old.remove();

    var overlay = document.createElement("div");
    overlay.id = "jjTvUpdateOverlay";
    overlay.style.cssText =
      "position:fixed;inset:0;z-index:999995;background:rgba(0,0,0,0.94);" +
      "display:flex;align-items:center;justify-content:center;padding:32px;";

    var actionsHtml = "";
    if (cfg.downloadUrl) {
      actionsHtml += '<button type="button" id="jjTvUpdateNowBtn" class="jj-det-btn primary" style="min-width:200px;">⬇ Update Now</button>';
    }
    if (!cfg.strict) {
      actionsHtml += '<button type="button" id="jjTvUpdateLaterBtn" class="jj-det-btn">Later</button>';
    } else {
      actionsHtml += '<button type="button" id="jjTvUpdateExitBtn" class="jj-det-btn">Exit App</button>';
    }

    overlay.innerHTML =
      '<div style="width:100%;max-width:520px;background:#121217;border:2px solid rgba(229,9,20,0.65);border-radius:20px;padding:32px 28px;text-align:center;color:#f8fafc;box-shadow:0 24px 60px rgba(0,0,0,0.95);">' +
        '<div style="font-size:48px;margin-bottom:10px;">' + esc(cfg.icon || "🚀") + '</div>' +
        '<div style="display:inline-block;background:#e50914;color:#fff;font-size:11px;font-weight:900;letter-spacing:1.4px;padding:4px 12px;border-radius:999px;margin-bottom:14px;">JJ MOVIES TV</div>' +
        '<h2 style="margin:0 0 10px;font-size:24px;font-weight:900;color:#fff;">' + esc(cfg.title) + '</h2>' +
        '<p style="margin:0 0 24px;font-size:15px;line-height:1.55;color:#cbd5e1;white-space:pre-line;">' + esc(cfg.message) + '</p>' +
        '<div style="display:flex;align-items:center;justify-content:center;gap:14px;flex-wrap:wrap;">' + actionsHtml + '</div>' +
      '</div>';

    appEl.appendChild(overlay);

    var updBtn = document.getElementById("jjTvUpdateNowBtn");
    var laterBtn = document.getElementById("jjTvUpdateLaterBtn");
    var exitBtn = document.getElementById("jjTvUpdateExitBtn");

    if (updBtn) {
      updBtn.addEventListener("click", function () {
        if (window.AndroidTV && typeof window.AndroidTV.downloadAndInstallApk === "function") {
          showTvToast("⬇ Downloading update...");
          window.AndroidTV.downloadAndInstallApk(cfg.downloadUrl);
        } else {
          window.location.href = cfg.downloadUrl;
        }
      });
      setTvFocus(updBtn);
    }
    if (laterBtn) {
      laterBtn.addEventListener("click", function () {
        overlay.remove();
        var heroPlay = document.getElementById("jjHeroPlayBtn");
        if (heroPlay) setTvFocus(heroPlay);
      });
      if (!updBtn) setTvFocus(laterBtn);
    }
    if (exitBtn) {
      exitBtn.addEventListener("click", function () {
        if (window.AndroidTV && typeof window.AndroidTV.exitApp === "function") {
          window.AndroidTV.exitApp();
        }
      });
      if (!updBtn) setTvFocus(exitBtn);
    }
  }

  function checkTvAppUpdates() {
    fetch("./api/movies?type=settings", { cache: "no-store" })
      .then(function (r) { return r.json(); })
      .then(function (rows) {
        if (!Array.isArray(rows)) return;
        var tvCtrl = rows.find(function (x) { return x && x.key === "tv_app_control_config"; });
        var cfg = (tvCtrl && tvCtrl.value) ? tvCtrl.value : null;
        if (!cfg) return;

        if (cfg.maintenance === true) {
          showTvUpdateOverlay({
            icon: "🛠️",
            title: "App Under Maintenance",
            message: cfg.maintenance_message || "JJ Movies TV is under maintenance. Please check back soon.",
            downloadUrl: "",
            strict: true
          });
          return;
        }

        var minVer = parseInt(cfg.tv_min_version_code || cfg.min_version_code, 10) || 1;
        var currentVer = getTvVersionCode();
        if (currentVer < minVer) {
          var tvDl = rows.find(function (x) { return x && x.key === "tv_app_download_config"; });
          var rawUrl = cfg.tv_update_url || cfg.update_url || (tvDl && tvDl.value && tvDl.value.url) || "";
          var finalUrl = resolveUpdateUrl(rawUrl);

          showTvUpdateOverlay({
            icon: "🚀",
            title: cfg.update_title || "Update JJ Movies TV",
            message: cfg.update_message || "New version of JJ Movies TV is available. Please update to continue.",
            downloadUrl: finalUrl,
            strict: cfg.force_update !== false
          });
        }
      })
      .catch(function () {});
  }

  // ---------- Live [TV] Note Bar ----------
  function loadTvLiveNotes() {
    fetch("./api/movies?type=messages", { cache: "no-store" })
      .then(function (r) { return r.json(); })
      .then(function (rows) {
        var tvNotes = (Array.isArray(rows) ? rows : []).filter(function (m) {
          return m && m.is_published !== false && /^\s*\[TV\]/i.test(String(m.title || "").trim());
        });
        renderTvLiveNoteBar(tvNotes);
      })
      .catch(function () {});
  }

  function renderTvLiveNoteBar(tvNotes) {
    var tvMain = document.getElementById("jjTvMain");
    var tvHero = document.getElementById("jjTvHero");
    if (!tvMain) return;

    var bar = document.getElementById("jjTvLiveNoteBar");
    if (!Array.isArray(tvNotes) || !tvNotes.length) {
      if (bar) bar.remove();
      if (tvNoteRotateTimer) clearInterval(tvNoteRotateTimer);
      return;
    }

    if (!bar) {
      bar = document.createElement("div");
      bar.id = "jjTvLiveNoteBar";
      bar.style.cssText =
        "display:flex;align-items:center;gap:12px;margin-top:16px;padding:10px 18px;" +
        "background:linear-gradient(90deg,rgba(229,9,20,0.26),rgba(16,16,20,0.96) 55%,rgba(229,9,20,0.14));" +
        "border:1.5px solid rgba(229,9,20,0.55);border-left:4px solid #e50914;border-radius:10px;";
      if (tvHero && tvHero.parentNode === tvMain) tvMain.insertBefore(bar, tvHero);
      else tvMain.prepend(bar);
    }

    var idx = 0;
    function paintNote(item) {
      var cleanTitle = String(item.title || "").replace(/^\s*\[TV\]\s*/i, "").trim();
      var cleanBody = String(item.message || "").replace(/\n?\|\|BTN:.*$/i, "").trim();
      bar.innerHTML =
        '<span style="background:#e50914;color:#fff;font-size:10px;font-weight:900;letter-spacing:1px;padding:4px 10px;border-radius:5px;flex-shrink:0;">📢 UPDATE</span>' +
        '<div style="color:#f8fafc;font-size:14px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;flex:1;">' +
          (cleanTitle ? '<strong style="color:#ff4d5a;margin-right:6px;">' + esc(cleanTitle) + ':</strong>' : '') +
          esc(cleanBody) +
        '</div>';
    }

    paintNote(tvNotes[0]);
    if (tvNoteRotateTimer) clearInterval(tvNoteRotateTimer);
    if (tvNotes.length > 1) {
      tvNoteRotateTimer = setInterval(function () {
        idx = (idx + 1) % tvNotes.length;
        paintNote(tvNotes[idx]);
      }, 5000);
    }
  }

  // ---------- Stream & Dolby Helpers ----------
  function isPlayableItem(m) {
    if (!m) return false;
    if (String(m.type || m.content_type || "").toLowerCase() === "series") return true;
    return Boolean(m.stream1 || m.stream2 || m.stream_url_1 || m.stream_url_2);
  }

  function splitDualLinks(raw) {
    var parts = String(raw || "").split("|").map(function (s) { return s.trim(); }).filter(Boolean);
    return { hd: parts[0] || "", saver: parts[1] || "" };
  }

  function isPrivateStream(rawUrl) {
    var val = String(rawUrl || "").trim();
    if (!val) return false;
    if (val === "stream/hd") return true;
    return !/^https?:\/\//i.test(val) && !/^[a-z0-9.-]+\.[a-z]{2,}\//i.test(val);
  }

  function isDolbyMovie(m) {
    if (!m) return false;
    var s1 = String(m.stream1 || m.stream_url_1 || "");
    var s2 = String(m.stream2 || m.stream_url_2 || "");
    if (isPrivateStream(s1) || isPrivateStream(s2)) return true;

    var blob = [
      m.title,
      m.description,
      m.pinLabel || m.pin_label,
      m.category,
      m.audioBadge || m.audio_badge
    ].join(" ");

    return /dolby|atmos|ddp|dd\+|eac3|ac3|5\.1/i.test(blob);
  }

  function getHighResImage(url, preferBackdrop) {
    var raw = String(url || "").trim();
    if (!raw || raw.indexOf("http") !== 0) return "";
    if (raw.indexOf("image.tmdb.org/t/p/") !== -1) {
      return raw.replace(/\/t\/p\/[^\/]+/, preferBackdrop ? "/t/p/w1280" : "/t/p/w500");
    }
    return raw;
  }

  function getCachedTmdbSync(movie) {
    var fallbackBackdrop = getHighResImage(movie.poster, true);
    var fallbackPoster = getHighResImage(movie.poster, false);
    var cacheKey = (movie.type === "series" ? "tv_" : "mv_") + String(movie.id || movie.title).toLowerCase();
    var cached = tvTmdbMemoryCache[cacheKey];
    if (cached) {
      return {
        _fetched: Boolean(cached._fetched),
        backdrop: cached.backdrop || fallbackBackdrop,
        poster: fallbackPoster || cached.poster || "",
        overview: movie.description || cached.overview || "",
        vote: cached.vote || ""
      };
    }
    return {
      _fetched: false,
      backdrop: fallbackBackdrop,
      poster: fallbackPoster,
      overview: movie.description || "",
      vote: ""
    };
  }

  function cleanTitleForTmdb(rawTitle) {
    return String(rawTitle || "")
      .replace(/[\(\[\{].*?[\)\]\}]/g, " ")
      .replace(/\b(1080p|720p|480p|2160p|4k|uhd|hdr|dolby|atmos|ddp5\.1|dd5\.1|5\.1|eac3|ac3|hevc|x264|x265|bluray|web-dl|webrip|hdrip|telugu|hindi|tamil|english|dual audio|multi audio)\b/gi, " ")
      .replace(/[._-]+/g, " ")
      .replace(/\s+/g, " ")
      .trim();
  }

  async function fetchTmdbMeta(movie) {
    var fallbackObj = getCachedTmdbSync(movie);
    if (!TMDB_API_KEY) return fallbackObj;

    var cacheKey = (movie.type === "series" ? "tv_" : "mv_") + String(movie.id || movie.title).toLowerCase();
    if (tvTmdbMemoryCache[cacheKey] && tvTmdbMemoryCache[cacheKey]._fetched) {
      return fallbackObj;
    }

    var cleanTitle = cleanTitleForTmdb(movie.title);
    if (!cleanTitle) return fallbackObj;

    var kind = movie.type === "series" ? "tv" : "movie";
    var yearParam = movie.year
      ? (kind === "tv" ? "&first_air_date_year=" + encodeURIComponent(movie.year) : "&year=" + encodeURIComponent(movie.year))
      : "";

    try {
      var hit = null;
      var url = "https://api.themoviedb.org/3/search/" + kind +
        "?api_key=" + encodeURIComponent(TMDB_API_KEY) +
        "&include_adult=false&language=en-US&query=" + encodeURIComponent(cleanTitle) + yearParam;
      var res = await fetch(url);
      var data = await res.json();
      if (data && Array.isArray(data.results) && data.results.length) {
        hit = data.results.find(function (r) { return Boolean(r.backdrop_path); }) || data.results[0];
      }

      if (!hit && yearParam) {
        var retryUrl = "https://api.themoviedb.org/3/search/" + kind +
          "?api_key=" + encodeURIComponent(TMDB_API_KEY) +
          "&include_adult=false&language=en-US&query=" + encodeURIComponent(cleanTitle);
        var retryRes = await fetch(retryUrl);
        var retryData = await retryRes.json();
        if (retryData && Array.isArray(retryData.results) && retryData.results.length) {
          hit = retryData.results.find(function (r) { return Boolean(r.backdrop_path); }) || retryData.results[0];
        }
      }

      if (!hit) {
        var multiUrl = "https://api.themoviedb.org/3/search/multi" +
          "?api_key=" + encodeURIComponent(TMDB_API_KEY) +
          "&include_adult=false&language=en-US&query=" + encodeURIComponent(cleanTitle);
        var multiRes = await fetch(multiUrl);
        var multiData = await multiRes.json();
        if (multiData && Array.isArray(multiData.results) && multiData.results.length) {
          hit = multiData.results.find(function (r) { return Boolean(r.backdrop_path); }) || multiData.results[0];
          if (hit && hit.media_type === "tv") kind = "tv";
          else if (hit && hit.media_type === "movie") kind = "movie";
        }
      }

      var backdropUrl = hit && hit.backdrop_path
        ? ("https://image.tmdb.org/t/p/w1280" + hit.backdrop_path)
        : "";

      if (!backdropUrl && hit && hit.id) {
        try {
          var imgRes = await fetch(
            "https://api.themoviedb.org/3/" + kind + "/" + hit.id + "/images?api_key=" + encodeURIComponent(TMDB_API_KEY)
          );
          var imgData = await imgRes.json();
          if (imgData && Array.isArray(imgData.backdrops) && imgData.backdrops.length) {
            backdropUrl = "https://image.tmdb.org/t/p/w1280" + imgData.backdrops[0].file_path;
          }
        } catch (e2) {}
      }

      var entry = {
        _fetched: true,
        backdrop: backdropUrl || fallbackObj.backdrop,
        poster: hit && hit.poster_path ? ("https://image.tmdb.org/t/p/w500" + hit.poster_path) : fallbackObj.poster,
        overview: hit && hit.overview ? hit.overview : fallbackObj.overview,
        vote: hit && hit.vote_average && hit.vote_average > 0 ? Number(hit.vote_average).toFixed(1) : ""
      };
      tvTmdbMemoryCache[cacheKey] = entry;
      saveTmdbCache();
      return {
        _fetched: true,
        backdrop: entry.backdrop,
        poster: fallbackObj.poster || entry.poster || "",
        overview: movie.description || entry.overview || "",
        vote: entry.vote
      };
    } catch (e) {}

    return fallbackObj;
  }

  function isDirectMediaUrl(url) {
    if (!url) return false;
    var val = String(url).trim();
    if (val.indexOf("ENC:") === 0) return true;
    return /\.(mp4|mkv|webm|m3u8|avi|mov|ts|flv|m4v)(\?.*)?$/i.test(val) ||
      /\/h\/\d+\/[a-f0-9]+\//i.test(val) ||
      /pixeldrain\.com\/api\/file\//i.test(val) ||
      /[?&]sig=/i.test(val);
  }

  function normalizeEmbedUrl(rawUrl) {
    var val = String(rawUrl || "").trim();
    if (!val) return "";
    if (!/^https?:\/\//i.test(val)) val = "https://" + val;
    if (val.indexOf("/e/") !== -1) return val;
    var m = val.match(/^(https?:\/\/[^\/]+)\/(?:d|v)\/([A-Za-z0-9_-]+)(\?.*)?$/i);
    if (m) return m[1] + "/e/" + m[2] + (m[3] || "");
    return val;
  }

  function closeTvEmbedPlayer() {
    var modal = document.getElementById("jjTvEmbedModal");
    if (!modal) return;
    modal.remove();
    if (tvLastFocusedBeforeEmbed && document.body.contains(tvLastFocusedBeforeEmbed)) {
      setTvFocus(tvLastFocusedBeforeEmbed);
    }
  }

  function openTvEmbedPlayer(title, embedUrl) {
    var cleanEmbed = normalizeEmbedUrl(embedUrl);
    if (window.AndroidVlc && typeof window.AndroidVlc.playEmbedInVlc === "function") {
      window.AndroidVlc.playEmbedInVlc(cleanEmbed, title || "JJ Movies TV");
      return;
    }
    if (window.AndroidTV && typeof window.AndroidTV.playEmbedInVlc === "function") {
      window.AndroidTV.playEmbedInVlc(cleanEmbed, title || "JJ Movies TV");
      return;
    }

    closeTvEmbedPlayer();
    tvLastFocusedBeforeEmbed = document.querySelector(".tv-focused") || document.activeElement;

    var modal = document.createElement("div");
    modal.id = "jjTvEmbedModal";
    modal.style.cssText = "position:fixed;inset:0;z-index:999990;background:#000000;display:flex;flex-direction:column;";
    modal.innerHTML =
      '<div style="display:flex;align-items:center;justify-content:space-between;padding:12px 22px;background:rgba(0,0,0,0.9);position:absolute;top:0;left:0;right:0;z-index:5;">' +
        '<div style="color:#fff;font-size:16px;font-weight:800;">' + esc(title || "JJ Movies TV") + '</div>' +
        '<button type="button" id="jjTvEmbedCloseBtn" style="background:#e50914;color:#fff;border:2px solid #fff;border-radius:8px;padding:8px 18px;font-size:13px;font-weight:900;cursor:pointer;">✕ Close</button>' +
      '</div>' +
      '<iframe src="' + esc(cleanEmbed) + '" allowfullscreen referrerpolicy="origin" style="width:100%;height:100%;border:0;flex:1;background:#000;"></iframe>';
    document.body.appendChild(modal);
    var closeBtn = document.getElementById("jjTvEmbedCloseBtn");
    if (closeBtn) {
      closeBtn.addEventListener("click", closeTvEmbedPlayer);
      setTvFocus(closeBtn);
    }
  }

  function syncSeriesEpisodesToNative(seriesTitle, episodesList, currentEpisodeId) {
    if (!Array.isArray(episodesList) || !episodesList.length) return;
    try {
      var compact = episodesList
        .filter(function (e) { return e && (e.stream_url_1 || e.stream_url_2); })
        .map(function (e) {
          return {
            id: String(e.id || ""),
            season: Number(e.season_number) || 1,
            episode: Number(e.episode_number) || 1,
            title: String(e.title || ""),
            stream1: String(e.stream_url_1 || ""),
            stream2: String(e.stream_url_2 || "")
          };
        });
      var jsonStr = JSON.stringify(compact);
      if (window.AndroidVlc && typeof window.AndroidVlc.setSeriesEpisodes === "function") {
        window.AndroidVlc.setSeriesEpisodes(String(seriesTitle || ""), jsonStr, String(currentEpisodeId || ""));
      } else if (window.AndroidTV && typeof window.AndroidTV.setSeriesEpisodes === "function") {
        window.AndroidTV.setSeriesEpisodes(String(seriesTitle || ""), jsonStr, String(currentEpisodeId || ""));
      }
    } catch (e) {}
  }

  async function fetchSignedPart(meta, partNum) {
    var qp = new URLSearchParams();
    if (meta && meta.id) qp.set("id", String(meta.id));
    if (meta && meta.episodeId) qp.set("episode_id", String(meta.episodeId));
    qp.set("server", (meta && meta.server) ? String(meta.server) : "1");
    if (partNum) qp.set("part", String(partNum));

    var res = await fetch("./api/get-token?" + qp.toString(), {
      method: "GET",
      credentials: "same-origin",
      cache: "no-store",
      headers: { "X-Requested-With": "JJMovies" }
    });
    if (!res.ok) return null;
    return res.json();
  }

  async function fetchExtraAudioTracks(meta) {
    if (!meta || (!meta.id && !meta.episodeId)) return [];
    try {
      var qp = new URLSearchParams();
      if (meta.episodeId) qp.set("episode_id", String(meta.episodeId));
      else qp.set("id", String(meta.id));
      qp.set("server", "audio");

      var res = await fetch("./api/get-token?" + qp.toString(), {
        method: "GET",
        credentials: "same-origin",
        cache: "no-store",
        headers: { "X-Requested-With": "JJMovies" }
      });
      if (!res.ok) return [];
      var data = await res.json();
      return Array.isArray(data && data.tracks) ? data.tracks : [];
    } catch (e) {
      return [];
    }
  }

  function triggerNativeVlc(hdUrl, saverUrl, title, audioTracks, seriesMeta) {
    if (seriesMeta && seriesMeta.seriesTitle && Array.isArray(seriesMeta.episodes) && seriesMeta.episodes.length) {
      syncSeriesEpisodesToNative(seriesMeta.seriesTitle, seriesMeta.episodes, seriesMeta.episodeId || "");
    }
    var safeTitle = String(title || "JJ Movies TV");
    var audioJson = JSON.stringify(Array.isArray(audioTracks) ? audioTracks : []);

    if (window.AndroidVlc && typeof window.AndroidVlc.playVideoWithAudio === "function") {
      window.AndroidVlc.playVideoWithAudio(String(hdUrl || ""), String(saverUrl || ""), audioJson, safeTitle);
      return true;
    }
    if (window.AndroidVlc && typeof window.AndroidVlc.playVideo === "function") {
      window.AndroidVlc.playVideo(String(hdUrl || saverUrl || ""), safeTitle);
      return true;
    }
    return false;
  }

  async function resolveAndPlayInVlc(title, rawStream, backupStream, meta) {
    if (tvIsLaunchingStream) return;
    var chosen = String(rawStream || "").trim() || String(backupStream || "").trim();
    if (!chosen) {
      showTvToast("Stream link not available");
      return;
    }

    tvIsLaunchingStream = true;
    setTimeout(function () { tvIsLaunchingStream = false; }, 1500);

    try {
      var dual = splitDualLinks(chosen);
      var serverNum = (meta && meta.server) ? String(meta.server) : "1";

      if (isPrivateStream(dual.hd) || isPrivateStream(chosen)) {
        showTvToast("🔊 Loading True Dolby 5.1 Stream...");
        var reqMeta = Object.assign({}, meta || {}, { server: serverNum });
        var p1 = fetchSignedPart(reqMeta, "1").catch(function () { return null; });
        var p2 = serverNum === "1"
          ? fetchSignedPart(reqMeta, "2").catch(function () { return null; })
          : Promise.resolve(null);
        var pAud = fetchExtraAudioTracks(reqMeta);

        var resAll = await Promise.all([p1, p2, pAud]);
        var d1 = resAll[0];
        var d2 = resAll[1];
        var audioTracks = Array.isArray(resAll[2]) ? resAll[2] : [];

        if (!d1 || !d1.url) throw new Error("Stream URL not found");
        var hdUrl = String(d1.url).trim();
        var saverUrl = (d2 && d2.url && String(d2.url).trim() !== hdUrl) ? String(d2.url).trim() : "";

        if ((d1.type === "external" || !isDirectMediaUrl(hdUrl)) && !isDirectMediaUrl(hdUrl)) {
          showTvToast("⚡ Opening in JJ TV Player...");
          openTvEmbedPlayer(title, hdUrl);
          return;
        }

        if (!triggerNativeVlc(hdUrl, saverUrl, title, audioTracks, meta)) {
          window.location.href = hdUrl;
        }
        return;
      }

      if (/pixeldrain\.com\/(?:u|api\/file)\//i.test(dual.hd) || /^[A-Za-z0-9_-]{6,20}$/.test(dual.hd)) {
        var m = dual.hd.match(/pixeldrain\.com\/(?:u|api\/file)\/([A-Za-z0-9_-]+)/i);
        var pid = m ? m[1] : dual.hd;
        var pdUrl = "https://pixeldrain.com/api/file/" + pid;
        var pdAud = await fetchExtraAudioTracks(meta);
        if (!triggerNativeVlc(pdUrl, "", title, pdAud, meta)) window.location.href = pdUrl;
        return;
      }

      var finalUrl = normalizeEmbedUrl(dual.hd);
      if (isDirectMediaUrl(finalUrl)) {
        var extAud = await fetchExtraAudioTracks(meta);
        if (!triggerNativeVlc(finalUrl, "", title, extAud, meta)) window.location.href = finalUrl;
      } else {
        showTvToast("⚡ Extracting stream for JJ TV Player...");
        openTvEmbedPlayer(title, finalUrl);
      }
    } catch (err) {
      if (backupStream && backupStream !== chosen) {
        tvIsLaunchingStream = false;
        var nextServer = (meta && meta.server === "2") ? "1" : "2";
        var nextMeta = Object.assign({}, meta || {}, { server: nextServer });
        resolveAndPlayInVlc(title, backupStream, "", nextMeta);
      } else {
        showTvToast("Stream Error: " + (err && err.message ? err.message : "Failed"));
      }
    }
  }

  // ---------- Brand Logo ----------
  function getJjSvgLogo(size) {
    return (
      '<svg width="' + size + '" height="' + size + '" viewBox="0 0 100 100" fill="none" xmlns="http://www.w3.org/2000/svg" style="position:relative;z-index:2;">' +
        '<defs>' +
          '<linearGradient id="jjRedGrad" x1="0" y1="0" x2="100" y2="100" gradientUnits="userSpaceOnUse">' +
            '<stop offset="0%" stop-color="#ff2a38"/>' +
            '<stop offset="100%" stop-color="#b8000c"/>' +
          '</linearGradient>' +
        '</defs>' +
        '<rect x="6" y="6" width="88" height="88" rx="22" fill="url(#jjRedGrad)"/>' +
        '<text x="50" y="66" text-anchor="middle" fill="#ffffff" font-family="Arial Black, Impact, sans-serif" font-weight="900" font-size="46" letter-spacing="-2">JJ</text>' +
      '</svg>'
    );
  }

  // ---------- TV Cinema Shell ----------
  function buildTvShell() {
    document.body.classList.add("jj-tv-active");

    if (!document.getElementById("jjTvSplash")) {
      var dots = "";
      for (var i = 1; i <= 12; i++) {
        dots += '<span style="--i:' + i + '"></span>';
      }
      var splash = document.createElement("div");
      splash.id = "jjTvSplash";
      splash.innerHTML =
        '<div class="jj-splash-logo-wrap">' +
          '<div class="jj-splash-glow"></div>' +
          getJjSvgLogo(106) +
        '</div>' +
        '<div style="color:#ff4d5a;font-size:12px;font-weight:900;letter-spacing:3px;">TRUE DOLBY 5.1 • CINEMA TV</div>' +
        '<div class="jj-dot-spinner">' + dots + '</div>';
      document.body.appendChild(splash);
    }

    if (!document.getElementById("jjTvApp")) {
      var app = document.createElement("div");
      app.id = "jjTvApp";
      app.innerHTML =
        '<aside id="jjTvSidebar">' +
          '<div class="jj-tv-brand">' + getJjSvgLogo(52) + '</div>' +
          '<div class="jj-tv-nav-list">' +
            '<button type="button" class="jj-tv-nav-item active" data-nav="home">' +
              '<svg viewBox="0 0 24 24"><path d="M12 3L2 12h3v8h6v-6h2v6h6v-8h3L12 3z"/></svg>' +
              '<span>Home</span>' +
            '</button>' +
            '<button type="button" class="jj-tv-nav-item dolby-nav" data-nav="dolby">' +
              '<svg viewBox="0 0 24 24"><path d="M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z"/></svg>' +
              '<span>Dolby 5.1</span>' +
            '</button>' +
            '<button type="button" class="jj-tv-nav-item" data-nav="series">' +
              '<svg viewBox="0 0 24 24"><path d="M21 3H3c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h5v2h8v-2h5c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm0 14H3V5h18v12zM10 8v6l5-3-5-3z"/></svg>' +
              '<span>Series</span>' +
            '</button>' +
            '<button type="button" class="jj-tv-nav-item" data-nav="movies">' +
              '<svg viewBox="0 0 24 24"><path d="M18 4l2 4h-3l-2-4h-2l2 4h-3l-2-4H8l2 4H7L5 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V4h-4z"/></svg>' +
              '<span>Movies</span>' +
            '</button>' +
            '<button type="button" class="jj-tv-nav-item" data-nav="categories">' +
              '<svg viewBox="0 0 24 24"><path d="M4 8h4V4H4v4zm6 12h4v-4h-4v4zm-6 0h4v-4H4v4zm0-6h4v-4H4v4zm6 0h4v-4h-4v4zm6-10v4h4V4h-4zm-6 4h4V4h-4v4zm6 6h4v-4h-4v4zm0 6h4v-4h-4v4z"/></svg>' +
              '<span>Categories</span>' +
            '</button>' +
            '<button type="button" class="jj-tv-nav-item" data-nav="search">' +
              '<svg viewBox="0 0 24 24"><path d="M15.5 14h-.79l-.28-.27A6.471 6.471 0 0016 9.5 6.5 6.5 0 109.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z"/></svg>' +
              '<span>Search</span>' +
            '</button>' +
          '</div>' +
        '</aside>' +
        '<main id="jjTvMain">' +
          '<section id="jjTvHero"></section>' +
          '<div id="jjTvRows"></div>' +
          '<section id="jjTvSearchPanel">' +
            '<div class="jj-tv-search-bar">' +
              '<span style="font-size:20px;">🔍</span>' +
              '<input type="text" id="jjTvSearchInput" placeholder="Search movies, series, Dolby 5.1..." autocomplete="off" />' +
            '</div>' +
            '<div id="jjTvSearchGrid" class="jj-tv-search-grid"></div>' +
          '</section>' +
        '</main>' +
        '<section id="jjTvDetails"></section>';
      document.body.appendChild(app);

      app.querySelectorAll(".jj-tv-nav-item").forEach(function (btn) {
        btn.addEventListener("click", function () {
          switchTvNav(btn.getAttribute("data-nav"));
        });
      });

      var sInput = document.getElementById("jjTvSearchInput");
      if (sInput) {
        sInput.addEventListener("input", renderTvSearchResults);
      }
      startTvClockUpdater();
    }
  }

  function hideSplashScreen() {
    var splash = document.getElementById("jjTvSplash");
    if (splash && !splash.classList.contains("hide")) {
      setTimeout(function () {
        splash.classList.add("hide");
      }, 450);
    }
  }

  function normalizeItems(rawList) {
    return (Array.isArray(rawList) ? rawList : []).map(function (item) {
      var s1 = item.stream1 || item.stream_url_1 || item.stream_url || "";
      var s2 = item.stream2 || item.stream_url_2 || "";
      var mapped = {
        id: item.id,
        title: item.title || "Untitled",
        year: item.year || item.release_year || "",
        runtime: item.runtime || "",
        category: item.category || "",
        type: String(item.type || item.content_type || "movie").toLowerCase() === "series" ? "series" : "movie",
        poster: item.poster || item.poster_url || "",
        description: item.description || "",
        pinned: Boolean(item.pinned || item.is_pinned === true),
        pinLabel: String(item.pinLabel || item.pin_label || "").trim(),
        audioBadge: String(item.audioBadge || item.audio_badge || "").trim(),
        trailer: item.trailer || item.trailer_url || "",
        stream1: s1,
        stream2: s2
      };
      mapped.isDolby = isDolbyMovie(mapped);
      return mapped;
    }).filter(isPlayableItem);
  }

  function scrollMainToTop() {
    var mainEl = document.getElementById("jjTvMain");
    if (mainEl) mainEl.scrollTop = 0;
  }

  function switchTvNav(navKey) {
    tvCurrentSection = navKey;
    document.querySelectorAll(".jj-tv-nav-item").forEach(function (b) {
      b.classList.toggle("active", b.getAttribute("data-nav") === navKey);
    });

    closeTvDetails();
    scrollMainToTop();

    var hero = document.getElementById("jjTvHero");
    var rows = document.getElementById("jjTvRows");
    var searchPanel = document.getElementById("jjTvSearchPanel");
    var noteBar = document.getElementById("jjTvLiveNoteBar");

    if (navKey === "search") {
      if (hero) hero.style.display = "none";
      if (rows) rows.style.display = "none";
      if (noteBar) noteBar.style.display = "none";
      if (searchPanel) searchPanel.classList.add("open");
      renderTvSearchResults();
      scrollMainToTop();
      var inp = document.getElementById("jjTvSearchInput");
      if (inp) setTvFocus(inp);
      return;
    }

    if (searchPanel) searchPanel.classList.remove("open");
    if (noteBar) noteBar.style.display = "flex";
    if (hero) hero.style.display = "block";
    if (rows) rows.style.display = "block";

    renderHeroAndRows(true);
    scrollMainToTop();

    setTimeout(function () {
      scrollMainToTop();
      var heroPlay = document.getElementById("jjHeroPlayBtn");
      if (heroPlay && heroPlay.offsetParent !== null) {
        setTvFocus(heroPlay);
      }
    }, 30);
  }

  function getFilteredBaseItems() {
    if (tvCurrentSection === "dolby") {
      return tvAllItems.filter(function (m) { return m.isDolby; });
    }
    if (tvCurrentSection === "series") {
      return tvAllItems.filter(function (m) { return m.type === "series"; });
    }
    if (tvCurrentSection === "movies") {
      return tvAllItems.filter(function (m) { return m.type === "movie"; });
    }
    if (tvCurrentSection === "categories" && tvSelectedCategory !== "all") {
      return tvAllItems.filter(function (m) {
        return String(m.category || "").toLowerCase() === tvSelectedCategory.toLowerCase();
      });
    }
    return tvAllItems;
  }

  function renderHeroAndRows(resetInitialFocus) {
    var base = getFilteredBaseItems();
    var dolbyAll = base.filter(function (m) { return m.isDolby; });
    var pinnedDolby = dolbyAll.filter(function (m) { return m.pinned; });
    var pinnedAny = base.filter(function (m) { return m.pinned; });

    var heroPool = pinnedDolby.length
      ? pinnedDolby.concat(dolbyAll.filter(function (m) { return !m.pinned; }))
      : (dolbyAll.length
          ? dolbyAll.concat(pinnedAny.filter(function (m) { return !m.isDolby; }))
          : (pinnedAny.length ? pinnedAny : base));

    tvHeroItems = heroPool.slice(0, 5);
    tvHeroIndex = 0;

    renderHeroSlide(0, Boolean(resetInitialFocus));
    if (tvHeroTimer) clearInterval(tvHeroTimer);
    if (tvHeroItems.length > 1) {
      tvHeroTimer = setInterval(function () {
        if (document.getElementById("jjTvDetails").classList.contains("open")) return;
        if (document.getElementById("jjTvEmbedModal")) return;
        if (document.getElementById("jjTvUpdateOverlay")) return;
        if (document.getElementById("jjTvExitOverlay")) return;
        tvHeroIndex = (tvHeroIndex + 1) % tvHeroItems.length;
        renderHeroSlide(tvHeroIndex, false);
      }, 7000);
    }

    var rowsContainer = document.getElementById("jjTvRows");
    if (!rowsContainer) return;
    rowsContainer.innerHTML = "";

    if (tvCurrentSection === "categories") {
      var cats = ["all"];
      tvAllItems.forEach(function (m) {
        if (m.category && cats.indexOf(m.category) === -1) cats.push(m.category);
      });
      var catBar = document.createElement("div");
      catBar.className = "jj-det-seasons";
      catBar.style.marginBottom = "20px";
      cats.forEach(function (cat) {
        var btn = document.createElement("button");
        btn.type = "button";
        btn.className = "jj-det-season-tab" + (tvSelectedCategory === cat ? " active" : "");
        btn.textContent = cat === "all" ? "ALL CATEGORIES" : cat.toUpperCase();
        btn.addEventListener("click", function () {
          tvSelectedCategory = cat;
          renderHeroAndRows(true);
          scrollMainToTop();
        });
        catBar.appendChild(btn);
      });
      rowsContainer.appendChild(catBar);
    }

    if (dolbyAll.length) {
      rowsContainer.appendChild(buildRowElement("🔊 Dolby 5.1 Surround Theatre", dolbyAll, false, true));
    }

    var top10List = base.slice(0, 10);
    if (top10List.length) {
      var topTitle = tvCurrentSection === "series"
        ? "Top 10 Series in JJ Movies Today"
        : (tvCurrentSection === "dolby" ? "Top 10 Dolby 5.1 Picks" : "Top 10 Movies in JJ Movies Today");
      rowsContainer.appendChild(buildRowElement(topTitle, top10List, true, false));
    }

    if (tvCurrentSection === "home") {
      var latestMovies = base.filter(function (m) { return m.type === "movie"; });
      if (latestMovies.length) {
        rowsContainer.appendChild(buildRowElement("Latest Movies", latestMovies, false, false));
      }
      var seriesList = base.filter(function (m) { return m.type === "series"; });
      if (seriesList.length) {
        rowsContainer.appendChild(buildRowElement("Popular Web Series", seriesList, false, false));
      }
    }

    var categoryMap = {};
    base.forEach(function (m) {
      var c = String(m.category || "").trim();
      if (!c) return;
      if (!categoryMap[c]) categoryMap[c] = [];
      categoryMap[c].push(m);
    });
    Object.keys(categoryMap).forEach(function (catName) {
      if (categoryMap[catName].length) {
        rowsContainer.appendChild(buildRowElement(catName + " Collection", categoryMap[catName], false, false));
      }
    });
  }

  function paintHeroSlide(idx, movie, tmdb, takeFocus) {
    var heroEl = document.getElementById("jjTvHero");
    if (!heroEl || !movie) return;
    heroEl.style.display = "block";
    heroEl.classList.toggle("dolby-spotlight", Boolean(movie.isDolby));
    var bgUrl = tmdb.backdrop || tmdb.poster || "";
    var descText = tmdb.overview || (movie.isDolby
      ? "Experience cinema-grade True Dolby 5.1 Surround Audio & crisp HD streaming on JJ Movies TV."
      : "Stream in Full HD with instant playback on JJ Movies TV.");
    var dotsHtml = tvHeroItems.map(function (_, i) {
      return '<span class="jj-hero-dot' + (i === idx ? " active" : "") + '"></span>';
    }).join("");

    var curFocused = document.querySelector(".tv-focused");
    var curFocusedId = curFocused ? curFocused.id : "";
    var hadHeroFocus = (curFocusedId === "jjHeroPlayBtn" || curFocusedId === "jjHeroS2Btn" || curFocusedId === "jjHeroInfoBtn");

    var hasServer2 = Boolean(movie.stream1 && movie.stream2);
    var clockStr = formatTvClock();

    heroEl.innerHTML =
      (bgUrl
        ? '<div class="jj-hero-media">' +
            '<img class="jj-hero-bg" id="jjHeroBgImg" src="' + esc(bgUrl) + '" alt="' + esc(movie.title) + '">' +
          '</div>'
        : '') +
      '<div class="jj-hero-gradient"></div>' +
      '<div class="jj-tv-top-status">' +
        '<span id="jjTvClockVal">' + esc(clockStr) + '</span>' +
        '<span>📶</span>' +
      '</div>' +
      '<div class="jj-hero-content">' +
        '<div class="jj-hero-brand-tag">' +
          (movie.isDolby ? '<span class="jj-tag-dolby">🔊 DOLBY 5.1 SURROUND</span>' : '') +
          '<span class="jj-tag-meta">HD</span>' +
          (tmdb.vote ? '<span class="jj-tag-meta" style="color:#ff4d5a;">★ ' + esc(tmdb.vote) + '</span>' : '') +
          (movie.year ? '<span class="jj-tag-meta">' + esc(movie.year) + '</span>' : '') +
          (movie.runtime ? '<span class="jj-tag-meta">' + esc(movie.runtime) + '</span>' : '') +
        '</div>' +
        '<h1 class="jj-hero-title">' + esc(movie.title) + '</h1>' +
        '<p class="jj-hero-desc">' + esc(descText) + '</p>' +
        '<div class="jj-hero-actions">' +
          '<button type="button" id="jjHeroPlayBtn" class="jj-btn-play-white">▶ Play Now</button>' +
          (hasServer2 ? '<button type="button" id="jjHeroS2Btn" class="jj-btn-info-dark">⚡ Server 2</button>' : '') +
          '<button type="button" id="jjHeroInfoBtn" class="jj-btn-info-dark">ⓘ Details</button>' +
        '</div>' +
      '</div>' +
      '<div class="jj-hero-dots">' + dotsHtml + '</div>';

    var playBtn = document.getElementById("jjHeroPlayBtn");
    var s2Btn = document.getElementById("jjHeroS2Btn");
    var infoBtn = document.getElementById("jjHeroInfoBtn");
    var blockedByOverlay = Boolean(document.getElementById("jjTvUpdateOverlay") || document.getElementById("jjTvExitOverlay"));

    if (playBtn) {
      playBtn.addEventListener("click", function () {
        if (movie.type === "series") {
          openTvDetails(movie);
        } else {
          resolveAndPlayInVlc(movie.title, movie.stream1, movie.stream2, { id: movie.id, server: "1" });
        }
      });
      if (!blockedByOverlay && (takeFocus || (hadHeroFocus && curFocusedId === "jjHeroPlayBtn"))) {
        setTvFocus(playBtn);
      }
    }
    if (s2Btn) {
      s2Btn.addEventListener("click", function () {
        resolveAndPlayInVlc(movie.title, movie.stream2, movie.stream1, { id: movie.id, server: "2" });
      });
      if (!blockedByOverlay && hadHeroFocus && curFocusedId === "jjHeroS2Btn") {
        setTvFocus(s2Btn);
      }
    }
    if (infoBtn) {
      infoBtn.addEventListener("click", function () {
        openTvDetails(movie);
      });
      if (!blockedByOverlay && hadHeroFocus && curFocusedId === "jjHeroInfoBtn") {
        setTvFocus(infoBtn);
      }
    }
  }

  function renderHeroSlide(idx, takeFocus) {
    var heroEl = document.getElementById("jjTvHero");
    if (!heroEl) return;
    var movie = tvHeroItems[idx];
    if (!movie) {
      heroEl.style.display = "none";
      return;
    }

    var cached = getCachedTmdbSync(movie);
    paintHeroSlide(idx, movie, cached, takeFocus);

    if (TMDB_API_KEY && !cached._fetched) {
      fetchTmdbMeta(movie).then(function (fresh) {
        if (tvHeroItems[idx] && String(tvHeroItems[idx].id) === String(movie.id)) {
          paintHeroSlide(idx, movie, fresh, false);
        }
      });
    }
  }

  function buildRowElement(title, items, isTop10, isDolbyRow) {
    var sec = document.createElement("section");
    sec.className = "jj-tv-row" + (isDolbyRow ? " dolby-theatre-row" : "");

    var header = document.createElement("div");
    header.className = "jj-tv-row-header";

    var h2 = document.createElement("h2");
    h2.className = "jj-tv-row-title";
    h2.textContent = title;
    header.appendChild(h2);

    if (isDolbyRow) {
      var badgeWrap = document.createElement("div");
      badgeWrap.className = "jj-dolby-row-meta";
      badgeWrap.innerHTML =
        '<span class="jj-dolby-pill-badge">TRUE 5.1 SURROUND</span>' +
        '<span class="jj-dolby-count-tag">' + items.length + (items.length === 1 ? " title" : " titles") + '</span>';
      header.appendChild(badgeWrap);
    }

    sec.appendChild(header);

    var track = document.createElement("div");
    track.className = "jj-tv-row-track";

    items.forEach(function (movie, idx) {
      track.appendChild(buildCardElement(movie, isTop10 ? (idx + 1) : 0));
    });

    sec.appendChild(track);
    return sec;
  }

  function buildCardElement(movie, rankNum) {
    var card = document.createElement("div");
    card.className = "jj-tv-card" + (rankNum > 0 ? " top10-card" : "") + (movie.isDolby ? " dolby-card" : "");
    card.setAttribute("tabindex", "0");

    var posterSrc = getHighResImage(movie.poster, false);
    var innerPoster =
      (movie.isDolby ? '<span class="jj-card-dolby-pill">🔊 DOLBY 5.1</span>' : '') +
      (posterSrc
        ? '<img src="' + esc(posterSrc) + '" alt="' + esc(movie.title) + '" loading="lazy">'
        : '<div class="jj-card-fallback">' + esc(movie.title) + '</div>') +
      '<span class="jj-card-bottom-tag' + (movie.isDolby ? " dolby-tag" : "") + '">' +
        (movie.isDolby ? "5.1 Surround" : (rankNum > 0 ? "Recently added" : (movie.type === "series" ? "Series" : "Watch Now"))) +
      '</span>';

    if (rankNum > 0) {
      card.innerHTML =
        '<span class="jj-top10-rank">' + rankNum + '</span>' +
        '<div class="jj-top10-poster-box">' + innerPoster + '</div>';
    } else {
      card.innerHTML = innerPoster;
    }

    var img = card.querySelector("img");
    if (img) {
      img.onerror = function () {
        var fb = document.createElement("div");
        fb.className = "jj-card-fallback";
        fb.textContent = movie.title;
        img.replaceWith(fb);
      };
    }

    card.addEventListener("click", function () {
      openTvDetails(movie);
    });

    return card;
  }

  function paintDetailsView(movie, tmdb) {
    var det = document.getElementById("jjTvDetails");
    if (!det) return;
    var bgUrl = tmdb.backdrop || tmdb.poster || "";
    var descText = tmdb.overview || "Watch in high definition with True Dolby 5.1 streaming on JJ Movies TV.";
    var isSeriesItem = movie.type === "series";
    var audioLabel = movie.isDolby
      ? "🔊 True Dolby 5.1 / DD+ Surround Audio • Bitstream Passthrough Ready"
      : "Stereo HD Audio • Direct Stream";

    var actionsHtml = "";
    if (!isSeriesItem) {
      actionsHtml += '<button type="button" id="jjDetPlayMain" class="jj-det-btn primary">▶ Play</button>';
      if (movie.stream1 && movie.stream2) {
        actionsHtml += '<button type="button" id="jjDetPlayS2" class="jj-det-btn">⚡ Server 2</button>';
      }
    }
    if (movie.trailer) {
      actionsHtml += '<a href="' + esc(movie.trailer) + '" target="_blank" rel="noopener noreferrer" class="jj-det-btn">🎬 Trailer</a>';
    }
    actionsHtml += '<button type="button" id="jjDetBackBtn" class="jj-det-btn">← Back</button>';

    det.innerHTML =
      (bgUrl
        ? '<div class="jj-det-media">' +
            '<img class="jj-det-backdrop" id="jjDetBgImg" src="' + esc(bgUrl) + '" alt="' + esc(movie.title) + '">' +
          '</div>'
        : '') +
      '<div class="jj-det-vignette"></div>' +
      '<div class="jj-det-body">' +
        '<div class="jj-det-top-brand">' +
          (movie.isDolby ? '<span class="jj-tag-dolby">🔊 DOLBY 5.1</span>' : '') +
          (movie.category ? '<span class="jj-tag-meta">' + esc(movie.category) + '</span>' : '') +
        '</div>' +
        '<h1 class="jj-det-title">' + esc(movie.title) + '</h1>' +
        '<div class="jj-det-meta-row">' +
          (movie.year ? '<span>' + esc(movie.year) + '</span>' : '') +
          (tmdb.vote ? '<span style="color:#ff4d5a;">★ ' + esc(tmdb.vote) + ' TMDB</span>' : '') +
          '<span class="jj-det-badge">U/A 13+</span>' +
          (movie.runtime ? '<span>' + esc(movie.runtime) + '</span>' : '') +
          '<span class="jj-det-badge">HD</span>' +
          (movie.isDolby ? '<span class="jj-det-badge dolby">DOLBY 5.1</span>' : '') +
        '</div>' +
        '<div class="jj-det-audio-line' + (movie.isDolby ? " dolby" : "") + '">' + esc(audioLabel) + '</div>' +
        '<p class="jj-det-desc">' + esc(descText) + '</p>' +
        '<div class="jj-det-actions">' + actionsHtml + '</div>' +
        (isSeriesItem ? '<div id="jjDetSeriesArea"><p style="color:#a1a1aa;">Loading episodes...</p></div>' : '') +
        '<div id="jjDetMoreLike"></div>' +
      '</div>';

    var playMain = document.getElementById("jjDetPlayMain");
    if (playMain) {
      playMain.addEventListener("click", function () {
        resolveAndPlayInVlc(movie.title, movie.stream1, movie.stream2, { id: movie.id, server: "1" });
      });
      setTvFocus(playMain);
    }

    var playS2 = document.getElementById("jjDetPlayS2");
    if (playS2) {
      playS2.addEventListener("click", function () {
        resolveAndPlayInVlc(movie.title, movie.stream2, movie.stream1, { id: movie.id, server: "2" });
      });
    }

    var backBtn = document.getElementById("jjDetBackBtn");
    if (backBtn) {
      backBtn.addEventListener("click", closeTvDetails);
      if (!playMain) setTvFocus(backBtn);
    }

    if (isSeriesItem) {
      loadTvSeriesEpisodes(movie);
    }

    var related = tvAllItems.filter(function (x) {
      return String(x.id) !== String(movie.id) &&
        ((movie.category && x.category === movie.category) || x.type === movie.type);
    }).slice(0, 10);
    var moreBox = document.getElementById("jjDetMoreLike");
    if (moreBox && related.length) {
      moreBox.appendChild(buildRowElement("More Like This", related, false, false));
    }
  }

  function openTvDetails(movie) {
    var det = document.getElementById("jjTvDetails");
    if (!det) return;
    tvLastFocusedBeforeDetails = document.querySelector(".tv-focused") || document.activeElement;

    var cached = getCachedTmdbSync(movie);
    det.classList.add("open");
    det.scrollTop = 0;
    paintDetailsView(movie, cached);

    if (TMDB_API_KEY && !cached._fetched) {
      fetchTmdbMeta(movie).then(function (fresh) {
        if (!det.classList.contains("open")) return;
        var titleEl = det.querySelector(".jj-det-title");
        if (titleEl && titleEl.textContent === movie.title) {
          var freshUrl = fresh.backdrop || fresh.poster || "";
          var bgEl = document.getElementById("jjDetBgImg");
          if (freshUrl && bgEl) bgEl.src = freshUrl;
          var descEl = det.querySelector(".jj-det-desc");
          if (descEl && fresh.overview) descEl.textContent = fresh.overview;
        }
      });
    }
  }

  async function loadTvSeriesEpisodes(movie) {
    var area = document.getElementById("jjDetSeriesArea");
    if (!area) return;
    try {
      var res = await fetch("./api/movies?type=episodes&movie_id=" + encodeURIComponent(movie.id), { cache: "no-store" });
      var eps = await res.json();
      if (!Array.isArray(eps) || !eps.length) {
        area.innerHTML = '<p style="color:#a1a1aa;">No episodes available yet.</p>';
        return;
      }

      syncSeriesEpisodesToNative(movie.title, eps, "");

      var seasons = [];
      eps.forEach(function (e) {
        var s = Number(e.season_number) || 1;
        if (seasons.indexOf(s) === -1) seasons.push(s);
      });
      seasons.sort(function (a, b) { return a - b; });
      var activeSeason = seasons[0];

      function renderSeason() {
        var tabsHtml = '<div class="jj-det-seasons">' + seasons.map(function (s) {
          return '<button type="button" class="jj-det-season-tab' + (s === activeSeason ? " active" : "") + '" data-s="' + s + '">Season ' + s + '</button>';
        }).join("") + '</div>';

        var list = eps.filter(function (e) {
          return (Number(e.season_number) || 1) === activeSeason && (e.stream_url_1 || e.stream_url_2);
        });

        var gridHtml = '<div class="jj-det-ep-grid">' + list.map(function (ep) {
          return (
            '<button type="button" class="jj-det-ep-card" data-epid="' + esc(ep.id) + '">' +
              '<strong style="font-size:14px;">▶ Episode ' + esc(ep.episode_number) + '</strong>' +
              '<span style="font-size:11px;opacity:0.85;">' + esc(ep.title || (movie.isDolby ? "Dolby 5.1 Audio" : "HD Stream")) + '</span>' +
            '</button>'
          );
        }).join("") + '</div>';

        area.innerHTML = tabsHtml + gridHtml;

        var firstEp = area.querySelector(".jj-det-ep-card");
        if (firstEp) setTvFocus(firstEp);

        area.querySelectorAll(".jj-det-season-tab").forEach(function (tab) {
          tab.addEventListener("click", function () {
            activeSeason = Number(tab.getAttribute("data-s"));
            renderSeason();
          });
        });

        area.querySelectorAll(".jj-det-ep-card").forEach(function (epBtn) {
          epBtn.addEventListener("click", function () {
            var ep = eps.find(function (x) { return String(x.id) === epBtn.getAttribute("data-epid"); });
            if (!ep) return;
            var label = movie.title + " • S" + activeSeason + " E" + ep.episode_number;
            resolveAndPlayInVlc(label, ep.stream_url_1, ep.stream_url_2, {
              id: movie.id,
              episodeId: ep.id,
              server: "1",
              seriesTitle: movie.title,
              episodes: eps
            });
          });
        });
      }

      renderSeason();
    } catch (err) {
      area.innerHTML = '<p style="color:#f87171;">Unable to load episodes.</p>';
    }
  }

  function closeTvDetails() {
    var det = document.getElementById("jjTvDetails");
    if (!det || !det.classList.contains("open")) return;
    det.classList.remove("open");
    det.innerHTML = "";
    if (tvLastFocusedBeforeDetails && document.body.contains(tvLastFocusedBeforeDetails)) {
      setTvFocus(tvLastFocusedBeforeDetails);
    } else {
      var fallback = document.getElementById("jjHeroPlayBtn") || document.querySelector(".jj-tv-card");
      if (fallback) setTvFocus(fallback);
    }
  }

  function renderTvSearchResults() {
    var grid = document.getElementById("jjTvSearchGrid");
    var inp = document.getElementById("jjTvSearchInput");
    if (!grid) return;
    var q = (inp ? inp.value : "").trim().toLowerCase();
    var matches = tvAllItems.filter(function (m) {
      if (!q) return true;
      if ((q === "dolby" || q === "5.1") && m.isDolby) return true;
      return (m.title || "").toLowerCase().indexOf(q) !== -1 ||
        (m.category || "").toLowerCase().indexOf(q) !== -1 ||
        (m.description || "").toLowerCase().indexOf(q) !== -1;
    });
    grid.innerHTML = "";
    matches.forEach(function (m) {
      grid.appendChild(buildCardElement(m, 0));
    });
  }

  // ---------- TV Remote D-Pad Navigation Engine ----------
  function setTvFocus(el) {
    if (!el) return;
    document.querySelectorAll(".tv-focused").forEach(function (prev) {
      if (prev !== el) prev.classList.remove("tv-focused");
    });
    el.classList.add("tv-focused");
    try {
      el.focus({ preventScroll: true });
      if (el.id === "jjHeroPlayBtn" || el.id === "jjHeroS2Btn" || el.id === "jjHeroInfoBtn" || el.id === "jjTvSearchInput") {
        scrollMainToTop();
        return;
      }
      var track = el.closest ? el.closest(".jj-tv-row-track") : null;
      if (track) {
        var elLeft = el.offsetLeft;
        var elRight = elLeft + el.offsetWidth;
        var viewLeft = track.scrollLeft;
        var viewRight = viewLeft + track.clientWidth;
        if (elLeft < viewLeft + 16) {
          track.scrollLeft = Math.max(0, elLeft - 16);
        } else if (elRight > viewRight - 16) {
          track.scrollLeft = Math.max(0, elRight - track.clientWidth + 16);
        }
      }
      el.scrollIntoView({ behavior: "auto", block: "nearest", inline: "nearest" });
    } catch (e) {}
  }

  function getVisibleItems(container, selector) {
    if (!container) return [];
    return Array.from(container.querySelectorAll(selector)).filter(function (el) {
      return el.offsetParent !== null;
    });
  }

  function getStructuredRows(rootEl) {
    var rows = [];
    if (rootEl.id === "jjTvDetails") {
      var act = getVisibleItems(rootEl, ".jj-det-actions button, .jj-det-actions a");
      if (act.length) rows.push(act);
      var seas = getVisibleItems(rootEl, ".jj-det-seasons button");
      if (seas.length) rows.push(seas);
      var eps = getVisibleItems(rootEl, ".jj-det-ep-grid button");
      if (eps.length) rows.push(eps);
      rootEl.querySelectorAll(".jj-tv-row-track").forEach(function (t) {
        var cards = getVisibleItems(t, ".jj-tv-card");
        if (cards.length) rows.push(cards);
      });
      return rows;
    }

    var searchPanel = document.getElementById("jjTvSearchPanel");
    if (searchPanel && searchPanel.classList.contains("open")) {
      var inp = document.getElementById("jjTvSearchInput");
      if (inp && inp.offsetParent !== null) rows.push([inp]);
      var gridCards = getVisibleItems(document.getElementById("jjTvSearchGrid"), ".jj-tv-card");
      if (gridCards.length) rows.push(gridCards);
      return rows;
    }

    var heroBtns = getVisibleItems(document.getElementById("jjTvHero"), ".jj-hero-actions button");
    if (heroBtns.length) rows.push(heroBtns);

    var catTabs = getVisibleItems(document.getElementById("jjTvRows"), ".jj-det-seasons button");
    if (catTabs.length) rows.push(catTabs);

    document.querySelectorAll("#jjTvRows .jj-tv-row-track").forEach(function (t) {
      var cards = getVisibleItems(t, ".jj-tv-card");
      if (cards.length) rows.push(cards);
    });
    return rows;
  }

  function pickNearestX(targetRow, refX) {
    var best = targetRow[0];
    var bestDist = Infinity;
    for (var i = 0; i < targetRow.length; i++) {
      var r = targetRow[i].getBoundingClientRect();
      var cx = r.left + r.width / 2;
      var d = Math.abs(cx - refX);
      if (d < bestDist) {
        bestDist = d;
        best = targetRow[i];
      }
    }
    return best;
  }

  function navigateDpad(dir) {
    var exitOverlay = document.getElementById("jjTvExitOverlay");
    if (exitOverlay) {
      var eBtns = getVisibleItems(exitOverlay, "button");
      if (!eBtns.length) return;
      var curE = document.querySelector(".tv-focused");
      var ei = eBtns.indexOf(curE);
      if (ei === -1) { setTvFocus(eBtns[0]); return; }
      if (dir === "ArrowRight" && ei + 1 < eBtns.length) setTvFocus(eBtns[ei + 1]);
      if (dir === "ArrowLeft" && ei - 1 >= 0) setTvFocus(eBtns[ei - 1]);
      return;
    }

    var offScreen = document.getElementById("jjTvOfflineScreen");
    if (offScreen && offScreen.style.display === "flex") {
      var retry = document.getElementById("jjTvOfflineRetryBtn");
      if (retry) setTvFocus(retry);
      return;
    }

    var updOverlay = document.getElementById("jjTvUpdateOverlay");
    if (updOverlay) {
      var uBtns = getVisibleItems(updOverlay, "button");
      if (!uBtns.length) return;
      var curU = document.querySelector(".tv-focused");
      var ui = uBtns.indexOf(curU);
      if (ui === -1) { setTvFocus(uBtns[0]); return; }
      if (dir === "ArrowRight" && ui + 1 < uBtns.length) setTvFocus(uBtns[ui + 1]);
      if (dir === "ArrowLeft" && ui - 1 >= 0) setTvFocus(uBtns[ui - 1]);
      return;
    }

    var embedModal = document.getElementById("jjTvEmbedModal");
    if (embedModal) {
      var btns = getVisibleItems(embedModal, "button");
      if (!btns.length) return;
      var curB = document.querySelector(".tv-focused");
      var bi = btns.indexOf(curB);
      if (bi === -1) { setTvFocus(btns[0]); return; }
      if (dir === "ArrowRight" && bi + 1 < btns.length) setTvFocus(btns[bi + 1]);
      if (dir === "ArrowLeft" && bi - 1 >= 0) setTvFocus(btns[bi - 1]);
      return;
    }

    var det = document.getElementById("jjTvDetails");
    var isDetailsOpen = Boolean(det && det.classList.contains("open"));
    var cur = document.querySelector(".tv-focused") || document.activeElement;

    if (!isDetailsOpen) {
      var sidebarItems = getVisibleItems(document.getElementById("jjTvSidebar"), ".jj-tv-nav-item");
      var sIdx = sidebarItems.indexOf(cur);
      if (sIdx !== -1) {
        if (dir === "ArrowDown" && sIdx + 1 < sidebarItems.length) {
          setTvFocus(sidebarItems[sIdx + 1]);
          return;
        }
        if (dir === "ArrowUp" && sIdx - 1 >= 0) {
          setTvFocus(sidebarItems[sIdx - 1]);
          return;
        }
        if (dir === "ArrowRight") {
          var mainRows = getStructuredRows(document.getElementById("jjTvMain"));
          if (mainRows.length && mainRows[0].length) {
            setTvFocus(mainRows[0][0]);
          }
          return;
        }
        return;
      }
    }

    var rootEl = isDetailsOpen ? det : document.getElementById("jjTvMain");
    var rows = getStructuredRows(rootEl);
    if (!rows.length) return;

    var curRowIdx = -1;
    var curColIdx = -1;
    for (var r = 0; r < rows.length; r++) {
      var c = rows[r].indexOf(cur);
      if (c !== -1) {
        curRowIdx = r;
        curColIdx = c;
        break;
      }
    }

    if (curRowIdx === -1) {
      setTvFocus(rows[0][0]);
      return;
    }

    if (dir === "ArrowRight") {
      if (curColIdx + 1 < rows[curRowIdx].length) {
        setTvFocus(rows[curRowIdx][curColIdx + 1]);
      }
      return;
    }

    if (dir === "ArrowLeft") {
      if (curColIdx - 1 >= 0) {
        setTvFocus(rows[curRowIdx][curColIdx - 1]);
      } else if (!isDetailsOpen) {
        var activeNav = document.querySelector("#jjTvSidebar .jj-tv-nav-item.active") ||
          document.querySelector("#jjTvSidebar .jj-tv-nav-item");
        if (activeNav) setTvFocus(activeNav);
      }
      return;
    }

    var curRect = cur.getBoundingClientRect();
    var refX = curRect.left + curRect.width / 2;

    if (dir === "ArrowDown") {
      if (curRowIdx + 1 < rows.length) {
        setTvFocus(pickNearestX(rows[curRowIdx + 1], refX));
      }
      return;
    }

    if (dir === "ArrowUp") {
      if (curRowIdx - 1 >= 0) {
        setTvFocus(pickNearestX(rows[curRowIdx - 1], refX));
      }
      return;
    }
  }

  window.handleTvBack = function () {
    if (document.getElementById("jjTvExitOverlay")) {
      closeTvExitDialog();
      return "handled";
    }
    var updOverlay = document.getElementById("jjTvUpdateOverlay");
    if (updOverlay) {
      var laterBtn = document.getElementById("jjTvUpdateLaterBtn");
      if (laterBtn) {
        laterBtn.click();
        return "handled";
      }
      return "exit";
    }
    if (document.getElementById("jjTvEmbedModal")) {
      closeTvEmbedPlayer();
      return "handled";
    }
    var det = document.getElementById("jjTvDetails");
    if (det && det.classList.contains("open")) {
      closeTvDetails();
      return "handled";
    }
    if (tvCurrentSection !== "home") {
      switchTvNav("home");
      return "handled";
    }
    openTvExitDialog();
    return "handled";
  };

  document.addEventListener("keydown", function (e) {
    var k = e.key;
    if (k === "ArrowUp" || k === "ArrowDown" || k === "ArrowLeft" || k === "ArrowRight") {
      if (document.activeElement && document.activeElement.tagName === "INPUT" && (k === "ArrowLeft" || k === "ArrowRight")) {
        return;
      }
      e.preventDefault();
      e.stopPropagation();
      e.stopImmediatePropagation();
      navigateDpad(k);
    } else if (k === "Enter" || k === " ") {
      var cur = document.querySelector(".tv-focused");
      if (cur && cur.tagName !== "INPUT") {
        e.preventDefault();
        e.stopPropagation();
        e.stopImmediatePropagation();
        var now = Date.now();
        if (now - tvLastEnterMs < 300) return;
        tvLastEnterMs = now;
        cur.click();
      }
    } else if (k === "Escape" || k === "Backspace") {
      var active = document.activeElement;
      if (active && active.tagName === "INPUT" && active.value) return;
      if (window.handleTvBack() === "handled") {
        e.preventDefault();
        e.stopPropagation();
        e.stopImmediatePropagation();
      }
    }
  }, true);

  function ingestMovies(list) {
    tvAllItems = normalizeItems(list);
    renderHeroAndRows(true);
    scrollMainToTop();
    hideSplashScreen();
  }

  function loadTvCatalog() {
    fetch("./api/movies?type=movies", { cache: "no-store" })
      .then(function (r) {
        if (!r.ok) throw new Error("HTTP " + r.status);
        return r.json();
      })
      .then(function (data) {
        try { localStorage.setItem(MOVIES_CACHE_KEY, JSON.stringify(data)); } catch (e) {}
        hideTvOfflineScreen();
        ingestMovies(data);
      })
      .catch(function () {
        try {
          var cached = JSON.parse(localStorage.getItem(MOVIES_CACHE_KEY) || "null");
          if (Array.isArray(cached) && cached.length) {
            ingestMovies(cached);
            showTvOfflineScreen(false);
            return;
          }
        } catch (e) {}
        hideSplashScreen();
        showTvOfflineScreen(true);
      });
  }

  buildTvShell();
  checkTvAppUpdates();
  loadTvLiveNotes();
  loadTvCatalog();
})();
