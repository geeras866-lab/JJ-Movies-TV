(function () {
  "use strict";

  var API_BASE = "./api";
  var TELEGRAM_BOT_USERNAME = "jj_files_bot";
  var MOVIES_CACHE_KEY = "jj_movies_cache_v6";
  var WATCHLIST_KEY = "jj_watchlist_v1";
  var RATED_KEY = "jj_rated_v1";

  var movies = [];
  var movieGrid = document.getElementById("movieGrid");
  var searchInput = document.getElementById("searchInput");
  var genreFilter = document.getElementById("genreFilter");
  var movieCount = document.getElementById("movieCount");
  var emptyMessage = document.getElementById("emptyMessage");
  var movieModal = document.getElementById("movieModal");
  var modalDetails = document.getElementById("modalDetails");

  var carouselInterval = null;
  var currentActiveStreamUrl = "";
  var currentActiveMovieTitle = "JJ Movies";
  var currentActiveResumeKey = "";
  var currentDetailMovieId = null;
  var currentDetailVersions = [];
  var currentDetailVersionsLoaded = false;
  var activeBottomTab = "home";
  var updatesFilterType = "all";
  var tokenPrefetchCache = Object.create(null);
  var audioPrefetchCache = Object.create(null);

  window.__JJ_APP_BLOCKED = false;

  // ---------- Environment Detection ----------
  function isTvAppMode() {
    var ua = navigator.userAgent || "";
    return /JJTV/i.test(ua) || /[?&]tv=1/.test(location.search);
  }

  function hasNativeVlcBridge() {
    return Boolean(
      window.AndroidVlc &&
      (typeof window.AndroidVlc.playVideoWithAudio === "function" ||
        typeof window.AndroidVlc.playVideoWithQuality === "function" ||
        typeof window.AndroidVlc.playVideo === "function")
    );
  }

  function hasNativeEmbedSniffer() {
    return Boolean(window.AndroidVlc && typeof window.AndroidVlc.playEmbedInVlc === "function");
  }

  function isRunningInsideApk() {
    var ua = navigator.userAgent || "";
    var isCap = Boolean(window.Capacitor && window.Capacitor.isNativePlatform && window.Capacitor.isNativePlatform());
    var isWv = /wv|Android.*Version\/[0-9.]+/i.test(ua);
    return isCap || isWv || isTvAppMode() || hasNativeVlcBridge() || window.location.protocol === "capacitor:" || window.location.hostname === "localhost";
  }

  // ---------- TV Mode Styling & D-Pad Focus Ring ----------
  (function initTvModeStyles() {
    if (!isTvAppMode()) return;
    document.body.classList.add("jj-tv-mode");
    var st = document.createElement("style");
    st.id = "jjTvMobileUiStyles";
    st.textContent =
      "body.jj-tv-mode { padding-bottom: 76px !important; cursor: none; }" +
      "body.jj-tv-mode .jj-bottom-nav { display: flex !important; }" +
      "body.jj-tv-mode .hero-carousel, body.jj-tv-mode .carousel-inner { min-height: 360px !important; }" +
      "body.jj-tv-mode *:focus, body.jj-tv-mode .tv-focused {" +
        "outline: 3px solid #ffffff !important;" +
        "outline-offset: 2px !important;" +
        "box-shadow: 0 0 0 5px rgba(255, 36, 80, 0.85), 0 12px 28px rgba(0, 0, 0, 0.9) !important;" +
        "transform: scale(1.04) !important;" +
        "transition: transform 0.14s ease, box-shadow 0.14s ease !important;" +
        "z-index: 20 !important;" +
      "}" +
      "body.jj-tv-mode .jj-bnav-item:focus, body.jj-tv-mode .jj-bnav-item.tv-focused {" +
        "background: rgba(255, 36, 80, 0.25) !important;" +
        "border-radius: 10px !important;" +
        "color: #ffffff !important;" +
      "}";
    document.head.appendChild(st);
  })();

  // ---------- PC Anti-Inspect Guard ----------
  (function initAntiInspectGuard() {
    if (isRunningInsideApk() || isTvAppMode()) return;

    document.addEventListener("contextmenu", function (e) {
      if (e.target && (e.target.tagName === "INPUT" || e.target.tagName === "TEXTAREA")) return;
      e.preventDefault();
    });

    document.addEventListener("keydown", function (e) {
      var key = (e.key || "").toUpperCase();
      var blocked =
        e.keyCode === 123 ||
        key === "F12" ||
        ((e.ctrlKey || e.metaKey) && e.shiftKey && (key === "I" || key === "J" || key === "C")) ||
        ((e.ctrlKey || e.metaKey) && (key === "U" || key === "S"));
      if (blocked) {
        e.preventDefault();
        e.stopPropagation();
        return false;
      }
    }, true);

    var isDesktopLike = !/Android|iPhone|iPad|iPod|Mobile/i.test(navigator.userAgent || "");
    if (!isDesktopLike) return;

    function triggerShield(active) {
      var shield = document.getElementById("jjDevShield");
      if (active) {
        currentActiveStreamUrl = "";
        var vid = document.getElementById("vlcInAppPlayer");
        if (vid) {
          try { vid.pause(); vid.removeAttribute("src"); vid.load(); } catch (e) {}
        }
        if (!shield) {
          shield = document.createElement("div");
          shield.id = "jjDevShield";
          shield.style.cssText =
            "position:fixed;inset:0;z-index:2147483647;background:#0b0d14;color:#f8fafc;" +
            "display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;padding:24px;";
          shield.innerHTML =
            '<div style="width:56px;height:56px;border-radius:14px;background:linear-gradient(135deg,#ff2450,#ff6b00);display:flex;align-items:center;justify-content:center;font-weight:900;font-size:24px;margin-bottom:14px;">JJ</div>' +
            '<h2 style="margin:0 0 8px;font-size:20px;">Protected Stream</h2>' +
            '<p style="margin:0;color:#94a3b8;font-size:13px;max-width:340px;">Please close Developer Tools to continue watching JJ Movies.</p>';
          document.body.appendChild(shield);
        }
      } else if (shield) {
        shield.remove();
      }
    }

    setInterval(function () {
      var widthDiff = Math.abs(window.outerWidth - window.innerWidth) > 170;
      var heightDiff = Math.abs(window.outerHeight - window.innerHeight) > 170;
      triggerShield(widthDiff || heightDiff);
    }, 1200);
  })();

  // ---------- Brand Splash Dismissal ----------
  (function initBrandSplash() {
    var splash = document.getElementById("jjBrandSplash");
    if (!splash) return;
    setTimeout(function () {
      splash.classList.add("fade-out");
      setTimeout(function () {
        if (splash && splash.parentNode) splash.remove();
      }, 480);
    }, isTvAppMode() ? 550 : 900);
  })();

  // ---------- Toast Helper ----------
  var toastTimer = null;
  function showToast(text) {
    var el = document.getElementById("jjToast");
    if (!el) {
      el = document.createElement("div");
      el.id = "jjToast";
      el.className = "jj-toast";
      document.body.appendChild(el);
    }
    el.textContent = text;
    el.classList.add("show");
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { el.classList.remove("show"); }, 2000);
  }

  // ---------- Watchlist & Rated Storage ----------
  function getStoredIdSet(key) {
    try {
      var arr = JSON.parse(localStorage.getItem(key) || "[]");
      return Array.isArray(arr) ? arr.map(String) : [];
    } catch (e) {
      return [];
    }
  }

  function saveStoredIdSet(key, arr) {
    try { localStorage.setItem(key, JSON.stringify(arr)); } catch (e) {}
  }

  function isInWatchlist(id) {
    return getStoredIdSet(WATCHLIST_KEY).indexOf(String(id)) !== -1;
  }

  function toggleWatchlist(id, btnEl) {
    var strId = String(id);
    var list = getStoredIdSet(WATCHLIST_KEY);
    var idx = list.indexOf(strId);
    var added = false;
    if (idx === -1) {
      list.unshift(strId);
      added = true;
    } else {
      list.splice(idx, 1);
    }
    saveStoredIdSet(WATCHLIST_KEY, list);
    showToast(added ? "Added to Watchlist" : "Removed from Watchlist");

    if (btnEl) {
      btnEl.classList.toggle("active", added);
      var lbl = btnEl.querySelector("span");
      if (lbl) lbl.textContent = added ? "In Watchlist" : "Watchlist";
      var svg = btnEl.querySelector("svg");
      if (svg) {
        svg.innerHTML = added
          ? '<path d="M20 6L9 17l-5-5" stroke="currentColor" stroke-width="2.4" fill="none" stroke-linecap="round" stroke-linejoin="round"/>'
          : '<path d="M12 5v14M5 12h14" stroke="currentColor" stroke-width="2.2" fill="none" stroke-linecap="round"/>';
      } else if (btnEl.classList.contains("btn-banner-secondary")) {
        btnEl.textContent = added ? "✓" : "+";
      }
    }
    renderWatchlistShelf();
    if (activeBottomTab === "myspace") renderMySpaceTab();
  }
  window.toggleWatchlist = toggleWatchlist;

  function isRated(id) {
    return getStoredIdSet(RATED_KEY).indexOf(String(id)) !== -1;
  }

  function toggleRateMovie(id, btnEl) {
    var strId = String(id);
    var list = getStoredIdSet(RATED_KEY);
    var idx = list.indexOf(strId);
    var liked = false;
    if (idx === -1) {
      list.unshift(strId);
      liked = true;
    } else {
      list.splice(idx, 1);
    }
    saveStoredIdSet(RATED_KEY, list);
    showToast(liked ? "Liked this title" : "Rating removed");
    if (btnEl) {
      btnEl.classList.toggle("active", liked);
      var lbl = btnEl.querySelector("span");
      if (lbl) lbl.textContent = liked ? "Rated" : "Rate";
    }
  }
  window.toggleRateMovie = toggleRateMovie;

  // ---------- Basic Helpers ----------
  function escapeHTML(value) {
    return String(value == null ? "" : value).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }

  function safeURL(value) {
    if (!value) return "";
    var val = String(value).trim();
    if (!val) return "";
    if (!val.startsWith("http://") && !val.startsWith("https://")) {
      val = "https://" + val;
    }
    return val;
  }

  function safeAppDownloadURL(value) {
    var val = String(value || "").trim();
    if (!val) return "";
    if (val === "./jj-movies.apk" || val === "/jj-movies.apk" || val === "jj-movies.apk") return "./jj-movies.apk";
    if (val === "./jj-movies-tv.apk" || val === "/jj-movies-tv.apk" || val === "jj-movies-tv.apk") return "./jj-movies-tv.apk";
    return safeURL(val);
  }

  function parseScreenshotsList(raw) {
    if (!raw) return [];
    if (Array.isArray(raw)) return raw.map(safeURL).filter(Boolean);
    return String(raw)
      .split(/[\n,]+/)
      .map(function (u) { return safeURL(u.trim()); })
      .filter(function (u) { return /^https?:\/\//i.test(u); });
  }

  // ---------- Auto Pre-DVD / CAM / HD Print Detection ----------
  function getPrintInfo(movie, extraVersions) {
    var tag = String((movie && movie.printQuality) || "").trim().toUpperCase();
    var combined = [
      movie && movie.audioBadge,
      movie && movie.pinLabel,
      movie && movie.title,
      movie && movie.description
    ].filter(Boolean).join(" ");

    if (Array.isArray(extraVersions) && extraVersions.length) {
      combined += " " + extraVersions.map(function (v) {
        return (v.quality || "") + " " + (v.audio_language || "");
      }).join(" ");
    }

    if (!tag) {
      if (/\b(hd[\s._-]*cam|cam[\s._-]*rip|cam)\b/i.test(combined)) {
        tag = "CAM";
      } else if (/\b(hdtc|hdts|v2[\s._-]*hdtc|telesync|telecine|ts[\s._-]*rip)\b/i.test(combined)) {
        tag = "HDTC";
      } else if (/\b(pre[\s._-]*dvd|predvd|dvd[\s._-]*scr|dvd[\s._-]*rip|theater[\s._-]*print|theatre[\s._-]*print|hq[\s._-]*s[\s._-]*print|s[\s._-]*print)\b/i.test(combined)) {
        tag = "PRE-DVD";
      } else if (movie && movie.screenshots && movie.screenshots.length > 0 && !/\b(ott|web[\s-]*dl|bluray|4k|atmos|dolby)\b/i.test(movie.audioBadge || "")) {
        tag = "PRE-DVD";
      }
    }

    if (tag === "CAM") {
      return { isPreDvd: true, cardBadge: "CAM", detailHighlight: "⚠ CAM • Theater Print", genreTag: "CAM Print" };
    }
    if (tag === "HDTC") {
      return { isPreDvd: true, cardBadge: "HDTC", detailHighlight: "⚠ HDTC • Theater Print", genreTag: "HDTC Print" };
    }
    if (tag === "PRE-DVD") {
      return { isPreDvd: true, cardBadge: "PRE-DVD", detailHighlight: "⚠ PRE-DVD • Theater Print", genreTag: "Pre-DVD" };
    }

    return {
      isPreDvd: false,
      cardBadge: (movie && (getMoviePinLabel(movie) || movie.category || (isSeries(movie) ? "SERIES" : "HD"))) || "HD",
      detailHighlight: (movie && movie.audioBadge) || "HD • Dolby Audio",
      genreTag: (movie && movie.audioBadge) || "Dolby HD"
    };
  }

  function applyAppDownloadUrlFromSettings(data) {
    if (isTvAppMode() || !Array.isArray(data)) return;

    function bindDownloadButtons(ids, rawUrl) {
      var targetUrl = safeAppDownloadURL(rawUrl);
      if (!targetUrl) return;
      var isExternal = /^https?:\/\//i.test(targetUrl);
      ids.forEach(function (id) {
        var el = document.getElementById(id);
        if (!el) return;
        el.setAttribute("href", targetUrl);
        if (isExternal) {
          el.removeAttribute("download");
          el.setAttribute("target", "_blank");
          el.setAttribute("rel", "noopener noreferrer");
        } else {
          el.setAttribute("download", "");
          el.removeAttribute("target");
          el.removeAttribute("rel");
        }
      });
    }

    var appCfgRow = data.find(function (r) { return r && r.key === "app_download_config"; });
    if (appCfgRow && appCfgRow.value && appCfgRow.value.url) {
      bindDownloadButtons(["navAppDownloadLink", "footerAppDownloadLink"], appCfgRow.value.url);
    }

    var tvDlRow = data.find(function (r) { return r && r.key === "tv_app_download_config"; });
    var tvCtrlRow = data.find(function (r) { return r && r.key === "tv_app_control_config"; });
    var tvUrl = (tvDlRow && tvDlRow.value && tvDlRow.value.url) ||
      (tvCtrlRow && tvCtrlRow.value && (tvCtrlRow.value.tv_update_url || tvCtrlRow.value.update_url)) || "";
    if (tvUrl) {
      bindDownloadButtons(["navTvDownloadLink", "footerTvDownloadLink"], tvUrl);
    }
  }

  // ---------- Strict App Maintenance & Version Control (Mobile + TV) ----------
  function getInstalledApkVersionCode() {
    try {
      if (window.AndroidVlc && typeof window.AndroidVlc.getAppVersionCode === "function") {
        var code = parseInt(window.AndroidVlc.getAppVersionCode(), 10);
        if (!isNaN(code) && code > 0) return code;
      }
      if (window.AndroidTV && typeof window.AndroidTV.getAppVersionCode === "function") {
        var code2 = parseInt(window.AndroidTV.getAppVersionCode(), 10);
        if (!isNaN(code2) && code2 > 0) return code2;
      }
    } catch (e) {}
    return 1;
  }

  function showStrictAppBlockOverlay(cfg) {
    window.__JJ_APP_BLOCKED = Boolean(cfg.strict !== false);
    var existing = document.getElementById("jjStrictBlockOverlay");
    if (existing) existing.remove();
    var noticeModal = document.getElementById("jjStartupNoticeModal");
    if (noticeModal) noticeModal.remove();

    var wrap = document.createElement("div");
    wrap.id = "jjStrictBlockOverlay";
    wrap.style.cssText =
      "position:fixed;inset:0;z-index:2147483647;background:#080d18;display:flex;align-items:center;justify-content:center;padding:24px;";

    var btnHtml = "";
    if (cfg.actionUrl) {
      if (isTvAppMode()) {
        btnHtml += '<button type="button" id="jjTvStrictUpdBtn" class="jj-strict-update-btn" style="display:inline-block;width:100%;padding:14px 18px;margin-top:18px;background:linear-gradient(135deg,#ff2450,#ff6b00);color:#fff;border:none;border-radius:12px;font-weight:800;font-size:15px;cursor:pointer;">⬇ ' + escapeHTML(cfg.actionLabel || "Update Now") + '</button>';
      } else {
        btnHtml += '<a class="jj-strict-update-btn" href="' + escapeHTML(cfg.actionUrl) + '" target="_blank" rel="noopener noreferrer" style="display:inline-block;width:100%;padding:14px 18px;margin-top:18px;background:linear-gradient(135deg,#ff2450,#ff6b00);color:#fff;text-decoration:none;border-radius:12px;font-weight:800;font-size:15px;">⬇ ' + escapeHTML(cfg.actionLabel || "Update New App") + '</a>';
      }
    }

    if (isTvAppMode() && cfg.strict === false) {
      btnHtml += '<button type="button" id="jjTvStrictLaterBtn" style="display:inline-block;width:100%;padding:12px 18px;margin-top:10px;background:#1e293b;color:#fff;border:1px solid rgba(255,255,255,0.2);border-radius:12px;font-weight:700;font-size:14px;cursor:pointer;">Later</button>';
    }

    wrap.innerHTML =
      '<div style="width:100%;max-width:420px;background:#111827;border:1.5px solid rgba(255,36,80,.55);border-radius:20px;padding:26px 22px;text-align:center;color:#f8fafc;box-shadow:0 24px 60px rgba(0,0,0,.95);">' +
        '<div style="font-size:44px;margin-bottom:10px;">' + escapeHTML(cfg.icon || "🛠️") + '</div>' +
        '<div style="display:inline-block;background:#ff2450;color:#fff;font-size:10px;font-weight:800;letter-spacing:1.2px;padding:3px 10px;border-radius:999px;margin-bottom:12px;">' + (isTvAppMode() ? "JJ MOVIES TV" : "JJ MOVIES") + '</div>' +
        '<h2 style="margin:0 0 10px;font-size:21px;font-weight:900;color:#fff;">' + escapeHTML(cfg.title) + '</h2>' +
        '<p style="margin:0;font-size:14px;line-height:1.6;color:#cbd5e1;white-space:pre-line;">' + escapeHTML(cfg.message) + '</p>' +
        btnHtml +
      '</div>';

    document.body.style.overflow = "hidden";
    document.body.appendChild(wrap);

    var tvUpd = document.getElementById("jjTvStrictUpdBtn");
    if (tvUpd) {
      tvUpd.addEventListener("click", function () {
        if (window.AndroidTV && typeof window.AndroidTV.downloadAndInstallApk === "function") {
          showToast("⬇ Downloading TV update...");
          window.AndroidTV.downloadAndInstallApk(cfg.actionUrl);
        } else {
          window.location.href = cfg.actionUrl;
        }
      });
      setTimeout(function () { tvUpd.focus(); }, 60);
    }

    var tvLater = document.getElementById("jjTvStrictLaterBtn");
    if (tvLater) {
      tvLater.addEventListener("click", function () {
        window.__JJ_APP_BLOCKED = false;
        document.body.style.overflow = "";
        wrap.remove();
        focusInitialTvElement();
      });
      if (!tvUpd) setTimeout(function () { tvLater.focus(); }, 60);
    }
  }

  function applyAppControlFromSettings(data) {
    if (!isRunningInsideApk() || !Array.isArray(data)) return;

    if (isTvAppMode()) {
      var tvRow = data.find(function (r) { return r && r.key === "tv_app_control_config"; });
      if (!tvRow || !tvRow.value) return;
      var tcfg = tvRow.value;

      if (tcfg.maintenance === true) {
        showStrictAppBlockOverlay({
          icon: "🛠️",
          title: "TV App Under Maintenance",
          message: tcfg.maintenance_message || "JJ Movies TV is currently under maintenance. Please check back soon.",
          actionUrl: "",
          strict: true
        });
        return;
      }

      var tvMin = parseInt(tcfg.tv_min_version_code || tcfg.min_version_code, 10) || 1;
      var tvCur = getInstalledApkVersionCode();
      if (tvCur < tvMin) {
        var tvDlRow = data.find(function (r) { return r && r.key === "tv_app_download_config"; });
        var tvLink = safeAppDownloadURL(tcfg.tv_update_url || tcfg.update_url || (tvDlRow && tvDlRow.value && tvDlRow.value.url) || "./jj-movies-tv.apk");
        showStrictAppBlockOverlay({
          icon: "🚀",
          title: tcfg.update_title || "Update JJ Movies TV",
          message: tcfg.update_message || "New version of JJ Movies TV is available. Please update to continue.",
          actionUrl: tvLink,
          actionLabel: "Update Now",
          strict: tcfg.force_update !== false
        });
      }
      return;
    }

    var ctrlRow = data.find(function (r) { return r && r.key === "app_control_config"; });
    if (!ctrlRow || !ctrlRow.value) return;
    var cfg = ctrlRow.value;

    if (cfg.maintenance === true) {
      showStrictAppBlockOverlay({
        icon: "🛠️",
        title: "App Under Maintenance",
        message: cfg.maintenance_message || "This app is currently under maintenance. Please check back soon.",
        actionUrl: "",
        actionLabel: "",
        strict: true
      });
      return;
    }

    var minVer = parseInt(cfg.min_version_code, 10) || 1;
    var currentVer = getInstalledApkVersionCode();
    if (currentVer < minVer) {
      var fallbackAppRow = data.find(function (r) { return r && r.key === "app_download_config"; });
      var downloadLink = safeAppDownloadURL(cfg.update_url || (fallbackAppRow && fallbackAppRow.value && fallbackAppRow.value.url) || "./jj-movies.apk");
      showStrictAppBlockOverlay({
        icon: "🚀",
        title: cfg.update_title || "Update New App",
        message: cfg.update_message || "You are using an older version of JJ Movies. Please update to continue.",
        actionUrl: downloadLink,
        actionLabel: "Update New App",
        strict: true
      });
    }
  }

  function buildTelegramBotStartUrl(versionOrId) {
    var payload = String(versionOrId == null ? "" : versionOrId).trim();
    if (!payload) return "https://t.me/" + TELEGRAM_BOT_USERNAME;
    return "https://t.me/" + TELEGRAM_BOT_USERNAME + "?start=" + encodeURIComponent(payload);
  }

  function isSeries(movie) {
    return Boolean(movie && movie.type === "series");
  }

  function hasWatchOnlineOption(movie) {
    if (!movie) return false;
    if (isSeries(movie)) return true;
    return Boolean(movie.stream1 || movie.stream2);
  }

  function getMoviePinLabel(movie) {
    if (!movie || movie.pinned !== true) return "";
    return String(movie.pinLabel || "").trim();
  }

  function getAdaptivePosterUrl(originalUrl, highRes) {
    if (!originalUrl) return "";
    var val = String(originalUrl).trim();
    if ((!val.startsWith("http://") && !val.startsWith("https://")) || val.includes(" ") || val.includes("api.telegram.org") || val.includes("t.me")) {
      return "";
    }
    var conn = navigator.connection || navigator.mozConnection || navigator.webkitConnection;
    var isWifi = Boolean(conn && conn.type === "wifi" && !conn.saveData);
    if (val.includes("image.tmdb.org/t/p/")) {
      if (highRes) return val.replace(/\/t\/p\/[^\/]+/, "/t/p/w780");
      return isWifi ? val.replace(/\/t\/p\/[^\/]+/, "/t/p/w500") : val.replace(/\/t\/p\/[^\/]+/, "/t/p/w342");
    }
    return val;
  }

  function handleMissingPoster(imgElement, movieTitle) {
    if (!imgElement || !imgElement.parentNode) return;
    if (imgElement.classList.contains("banner-bg-img") || imgElement.classList.contains("hs-hero-img")) {
      imgElement.style.display = "none";
      return;
    }
    var placeholder = document.createElement("div");
    placeholder.className = "poster-placeholder";
    placeholder.textContent = movieTitle || "Movie";
    imgElement.replaceWith(placeholder);
  }
  window.handleMissingPoster = handleMissingPoster;

  // ---------- Continue Watching Helpers ----------
  function computeResumeStorageKey(meta, fallbackTitle) {
    if (meta && meta.episodeId) return "jj_watch_pos_ep_" + String(meta.episodeId);
    if (meta && meta.id) return "jj_watch_pos_movie_" + String(meta.id);
    var cleanTitle = String(fallbackTitle || currentActiveMovieTitle || "").trim().toLowerCase().replace(/[^a-z0-9]+/g, "_");
    return cleanTitle ? ("jj_watch_pos_title_" + cleanTitle) : "";
  }

  function saveVideoResumeTime(video, key) {
    var storageKey = key || currentActiveResumeKey;
    if (!video || !storageKey) return;
    var sec = Number(video.currentTime);
    if (!Number.isFinite(sec) || sec < 3) return;
    if (Number.isFinite(video.duration) && video.duration > 15 && sec > video.duration - 8) return;
    try { localStorage.setItem(storageKey, JSON.stringify({ time: Math.floor(sec), updatedAt: Date.now() })); } catch (e) {}
  }

  function getSavedVideoResumeTime(key) {
    var storageKey = key || currentActiveResumeKey;
    if (!storageKey) return 0;
    try {
      var parsed = JSON.parse(localStorage.getItem(storageKey) || "null");
      if (parsed && typeof parsed.time === "number" && parsed.time > 3) return Math.floor(parsed.time);
    } catch (e) {}
    return 0;
  }

  // ---------- API & 0ms Background Token + Extra Audio Prefetch ----------
  async function fetchFromApi(type, params) {
    var query = new URLSearchParams(Object.assign({ type: type }, params || {})).toString();
    var res = await fetch(API_BASE + "/movies?" + query, { cache: "no-store" });
    if (!res.ok) throw new Error("API request failed: " + res.status);
    return res.json();
  }

  async function fetchSignedStreamUrl(meta) {
    var qp = new URLSearchParams();
    if (meta && meta.episodeId) {
      qp.set("episode_id", String(meta.episodeId));
      if (meta.server) qp.set("server", String(meta.server));
    } else if (meta && meta.id) {
      qp.set("id", String(meta.id));
      if (meta.server) qp.set("server", String(meta.server));
    } else {
      throw new Error("Missing stream reference");
    }
    if (meta && meta.part) qp.set("part", String(meta.part));

    var res = await fetch(API_BASE + "/get-token?" + qp.toString(), {
      method: "GET",
      credentials: "same-origin",
      cache: "no-store",
      headers: { "X-Requested-With": "JJMovies" }
    });
    if (!res.ok) throw new Error("Stream unavailable (" + res.status + ")");
    var data = await res.json();
    if (!data || !data.url) throw new Error("Invalid stream response");
    var resolved = String(data.url).trim();
    if (data.type === "external") {
      return normalizeStreamUrl(resolved);
    }
    return resolved;
  }

  function fetchExtraAudioTracks(meta) {
    if (!meta || (!meta.id && !meta.episodeId)) return Promise.resolve([]);
    var key = meta.episodeId ? ("ep_" + String(meta.episodeId)) : ("mv_" + String(meta.id));
    var now = Date.now();
    if (audioPrefetchCache[key] && audioPrefetchCache[key].exp > now) {
      return audioPrefetchCache[key].promise;
    }

    var qp = new URLSearchParams();
    if (meta.episodeId) qp.set("episode_id", String(meta.episodeId));
    else qp.set("id", String(meta.id));
    qp.set("server", "audio");

    var p = fetch(API_BASE + "/get-token?" + qp.toString(), {
      method: "GET",
      credentials: "same-origin",
      cache: "no-store",
      headers: { "X-Requested-With": "JJMovies" }
    })
      .then(function (res) { return res.ok ? res.json() : { tracks: [] }; })
      .then(function (data) { return Array.isArray(data && data.tracks) ? data.tracks : []; })
      .catch(function () {
        if (audioPrefetchCache[key] && audioPrefetchCache[key].promise === p) {
          delete audioPrefetchCache[key];
        }
        return [];
      });

    audioPrefetchCache[key] = { promise: p, exp: now + 90000 };
    return p;
  }

  function splitDualLinks(raw) {
    var parts = String(raw || "").split("|").map(function (s) { return s.trim(); }).filter(Boolean);
    return { hd: parts[0] || "", saver: parts[1] || "" };
  }

  function isDirectVideoFile(url) {
    if (!url) return false;
    var val = String(url).trim();
    if (/[?&]sig=/i.test(val)) return true;
    if (/pixeldrain\.com\/api\/file\//i.test(val)) return true;
    return /\.(mp4|mkv|webm|m3u8|avi|mov|flv|m4v)(\?.*)?$/i.test(val);
  }

  function isOpaqueStreamRef(val) {
    var s = String(val || "").trim();
    if (!s) return false;
    if (s === "stream/hd") return true;
    if (/^https?:\/\//i.test(s)) return false;
    if (/^[a-z0-9.-]+\.[a-z]{2,}\//i.test(s)) return false;
    return true;
  }

  function extractPixeldrainId(rawUrl) {
    var val = String(rawUrl || "").trim();
    if (!val) return "";
    var m = val.match(/pixeldrain\.com\/(?:u|api\/file)\/([A-Za-z0-9_-]+)/i);
    return m ? m[1] : "";
  }

  function normalizeStreamUrl(url) {
    var raw = String(url || "").trim();
    if (!raw) return "";
    var pid = extractPixeldrainId(raw);
    if (pid) return "https://pixeldrain.com/api/file/" + pid;

    var u = safeURL(raw);
    if (!u || isDirectVideoFile(u)) return u;
    if (u.indexOf("/e/") !== -1) return u;

    var m = u.match(/^(https?:\/\/[^\/]+)\/(?:d|v)\/([A-Za-z0-9_-]+)(\?.*)?$/i);
    if (m) return m[1] + "/e/" + m[2] + (m[3] || "");

    return u.replace(/streamlare\.com\/(v|d)\//i, "streamlare.com/e/");
  }

  function getTokenPrefetchKey(meta) {
    if (!meta) return "";
    var base = meta.episodeId ? ("ep_" + String(meta.episodeId)) : ("mv_" + String(meta.id || ""));
    return base + "_s" + String(meta.server || "1") + "_p" + String(meta.part || "1");
  }

  function prefetchStreamToken(rawUrl, meta) {
    var raw = String(rawUrl || "").trim();
    if (!raw || !isOpaqueStreamRef(raw)) return Promise.resolve(normalizeStreamUrl(raw));

    var key = getTokenPrefetchKey(meta);
    var now = Date.now();
    if (key && tokenPrefetchCache[key] && tokenPrefetchCache[key].exp > now) {
      return tokenPrefetchCache[key].promise;
    }

    var p = fetchSignedStreamUrl(meta).catch(function (err) {
      if (key && tokenPrefetchCache[key] && tokenPrefetchCache[key].promise === p) {
        delete tokenPrefetchCache[key];
      }
      throw err;
    });

    if (key) {
      tokenPrefetchCache[key] = { promise: p, exp: now + 90000 };
    }
    return p;
  }

  async function resolvePlayableUrl(rawUrl, meta) {
    var raw = String(rawUrl || "").trim();
    if (!raw) throw new Error("Empty stream link");
    if (isOpaqueStreamRef(raw)) {
      return prefetchStreamToken(raw, meta);
    }
    return normalizeStreamUrl(raw);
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
      }
    } catch (e) {}
  }

  function launchNativeVlc(hdUrl, saverUrl, title, extraAudioTracks, seriesMeta) {
    if (window.__JJ_APP_BLOCKED) return false;
    if (seriesMeta && seriesMeta.seriesTitle && Array.isArray(seriesMeta.episodes) && seriesMeta.episodes.length) {
      syncSeriesEpisodesToNative(seriesMeta.seriesTitle, seriesMeta.episodes, seriesMeta.episodeId || "");
    }
    var safeTitle = String(title || currentActiveMovieTitle || "JJ Movies");
    var tracksJson = JSON.stringify(Array.isArray(extraAudioTracks) ? extraAudioTracks : []);

    if (window.AndroidVlc && typeof window.AndroidVlc.playVideoWithAudio === "function") {
      window.AndroidVlc.playVideoWithAudio(String(hdUrl || ""), String(saverUrl || ""), tracksJson, safeTitle);
      return true;
    }
    if (window.AndroidVlc && typeof window.AndroidVlc.playVideoWithQuality === "function") {
      window.AndroidVlc.playVideoWithQuality(String(hdUrl || ""), String(saverUrl || ""), safeTitle);
      return true;
    }
    if (hasNativeVlcBridge() && (hdUrl || saverUrl)) {
      window.AndroidVlc.playVideo(String(hdUrl || saverUrl), safeTitle);
      return true;
    }
    return false;
  }

  function launchNativeEmbedSniffer(embedUrl, title) {
    if (window.__JJ_APP_BLOCKED || !embedUrl) return false;
    if (hasNativeEmbedSniffer()) {
      window.AndroidVlc.playEmbedInVlc(String(normalizeStreamUrl(embedUrl)), String(title || currentActiveMovieTitle || "JJ Movies"));
      return true;
    }
    return false;
  }

  async function launchServer1Vlc(s1, cleanTitle, meta) {
    try {
      showToast("⚡ Starting player...");
      var dual = splitDualLinks(s1);
      var hdPromise = dual.hd
        ? resolvePlayableUrl(dual.hd, Object.assign({}, meta || {}, { server: "1", part: "1" })).catch(function () { return ""; })
        : Promise.resolve("");
      var saverPromise = (dual.saver || isOpaqueStreamRef(s1))
        ? resolvePlayableUrl(dual.saver || s1, Object.assign({}, meta || {}, { server: "1", part: "2" })).catch(function () { return ""; })
        : Promise.resolve("");
      var audioPromise = fetchExtraAudioTracks(meta);

      var results = await Promise.all([hdPromise, saverPromise, audioPromise]);
      var hdUrl = results[0] || "";
      var saverUrl = results[1] && results[1] !== hdUrl ? results[1] : "";
      var audioTracks = Array.isArray(results[2]) ? results[2] : [];

      if (hdUrl && !isDirectVideoFile(hdUrl)) {
        if (launchNativeEmbedSniffer(hdUrl, cleanTitle)) {
          return true;
        }
        ensureInAppPlayerModal();
        var modal = document.getElementById("inAppVideoModal");
        var titleElem = document.getElementById("modalMovieTitle");
        var serverContainer = document.getElementById("serverSwitchContainer");
        if (titleElem) titleElem.textContent = cleanTitle;
        if (serverContainer) serverContainer.innerHTML = "";
        if (modal) modal.style.display = "flex";
        try { history.pushState({ jjPlayerOpen: true }, "", window.location.href); } catch (e) {}
        playMovieStream(hdUrl, cleanTitle, Object.assign({}, meta || {}, { server: "1", part: "1" }));
        return true;
      }

      if (hdUrl || saverUrl) {
        currentActiveStreamUrl = hdUrl || saverUrl;
        launchNativeVlc(hdUrl, saverUrl, cleanTitle, audioTracks, meta);
        return true;
      }
    } catch (err) {
      showToast("Stream unavailable. Try again.");
    }
    return false;
  }

  async function launchServer2Direct(s2, cleanTitle, meta) {
    try {
      showToast("⚡ Starting Server 2...");
      var s2Url = await resolvePlayableUrl(s2, Object.assign({}, meta || {}, { server: "2" }));
      if (!s2Url) throw new Error("Empty URL");
      currentActiveStreamUrl = s2Url;
      if (isDirectVideoFile(s2Url)) {
        var audioTracks = await fetchExtraAudioTracks(meta);
        return launchNativeVlc(s2Url, "", cleanTitle, audioTracks, meta);
      }
      return launchNativeEmbedSniffer(s2Url, cleanTitle);
    } catch (err) {
      showToast("Server 2 unavailable.");
      return false;
    }
  }

  // ---------- Fullscreen & Orientation ----------
  function lockLandscape() {
    try {
      var P = window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.ScreenOrientation;
      if (P) { P.lock({ orientation: "landscape" }); return; }
    } catch (e) {}
    if (screen.orientation && screen.orientation.lock) {
      screen.orientation.lock("landscape").catch(function () {});
    }
  }

  function unlockOrientation() {
    try {
      var P = window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.ScreenOrientation;
      if (P) { P.unlock(); return; }
    } catch (e) {}
    if (screen.orientation && screen.orientation.unlock) {
      try { screen.orientation.unlock(); } catch (e) {}
    }
  }

  function jjFsTarget() {
    return document.getElementById("vlcInAppIframe") || document.getElementById("vlcInAppPlayer") || document.getElementById("jjPlayerStage");
  }

  function isInFullscreen() {
    return Boolean(document.fullscreenElement || document.webkitFullscreenElement);
  }

  async function enterTrueFullscreen() {
    var el = jjFsTarget();
    if (!el) return;
    try {
      if (el.requestFullscreen) await el.requestFullscreen();
      else if (el.webkitRequestFullscreen) el.webkitRequestFullscreen();
    } catch (e) {}
  }

  async function exitTrueFullscreen() {
    try {
      if (document.fullscreenElement && document.exitFullscreen) await document.exitFullscreen();
      else if (document.webkitFullscreenElement && document.webkitExitFullscreen) document.webkitExitFullscreen();
    } catch (e) {}
    var btn = document.getElementById("jjFullscreenBtn");
    if (btn) btn.textContent = "⛶ Fullscreen";
  }

  function togglePlayerFullscreen() {
    if (isInFullscreen()) exitTrueFullscreen();
    else enterTrueFullscreen();
  }

  function handleFsChange() {
    var btn = document.getElementById("jjFullscreenBtn");
    if (isInFullscreen()) {
      lockLandscape();
      if (btn) btn.textContent = "✕ Exit";
    } else {
      unlockOrientation();
      if (btn) btn.textContent = "⛶ Fullscreen";
    }
  }
  document.addEventListener("fullscreenchange", handleFsChange);
  document.addEventListener("webkitfullscreenchange", handleFsChange);

  // ---------- In-App Web / Embed Player Modal ----------
  function ensureInAppPlayerModal() {
    if (document.getElementById("inAppVideoModal")) return;
    var modal = document.createElement("div");
    modal.id = "inAppVideoModal";
    modal.className = "jj-player-modal-overlay";
    modal.style.display = "none";
    modal.innerHTML =
      '<div class="jj-player-modal-box">' +
        '<div class="jj-player-header">' +
          '<div class="jj-player-title-wrap">' +
            '<span class="jj-vlc-badge">▶ JJ PLAYER</span>' +
            '<h3 id="modalMovieTitle" class="jj-player-title">Playing</h3>' +
          '</div>' +
          '<div style="display:flex;align-items:center;gap:6px;flex-shrink:0;">' +
            '<button type="button" id="jjFullscreenBtn" onclick="togglePlayerFullscreen()" style="background:linear-gradient(135deg,#ff2450,#ff6b00);border:none;color:#fff;font-size:11px;font-weight:800;padding:6px 10px;border-radius:6px;cursor:pointer;">⛶ Fullscreen</button>' +
            '<button type="button" class="jj-player-close" onclick="closeInAppPlayer()" aria-label="Close">&times;</button>' +
          '</div>' +
        '</div>' +
        '<div id="serverSwitchContainer" class="jj-server-bar"></div>' +
        '<div id="jjPlayerStage" class="jj-player-stage"></div>' +
      '</div>';
    modal.addEventListener("click", function (e) { if (e.target === modal) closeInAppPlayer(); });
    document.body.appendChild(modal);
  }

  function openMoviePlayerById(movieId) {
    if (window.__JJ_APP_BLOCKED) return;
    var movie = movies.find(function (item) { return String(item.id) === String(movieId); });
    if (!movie) return;
    openServerSelection(movie.title, movie.stream1, movie.stream2, { id: movie.id });
  }

  async function openServerSelection(title, s1, s2, meta) {
    if (window.__JJ_APP_BLOCKED) return;
    var cleanTitle = title || "JJ Movies";
    currentActiveMovieTitle = cleanTitle;
    currentActiveResumeKey = computeResumeStorageKey(meta, cleanTitle);

    if (!s1 && !s2) return;

    if (hasNativeVlcBridge() && s1 && !s2) {
      await launchServer1Vlc(s1, cleanTitle, meta);
      return;
    }

    if (hasNativeVlcBridge() && !s1 && s2) {
      var launched = await launchServer2Direct(s2, cleanTitle, meta);
      if (launched) return;
    }

    ensureInAppPlayerModal();
    var modal = document.getElementById("inAppVideoModal");
    var titleElem = document.getElementById("modalMovieTitle");
    var serverContainer = document.getElementById("serverSwitchContainer");
    if (!modal) return;

    if (titleElem) titleElem.textContent = cleanTitle;
    modal.style.display = "flex";
    try { history.pushState({ jjPlayerOpen: true }, "", window.location.href); } catch (e) {}

    serverContainer.innerHTML = "";
    var dualS1 = splitDualLinks(s1);

    if (s1) {
      var btn1 = document.createElement("button");
      btn1.type = "button";
      btn1.className = "jj-server-btn active";
      btn1.textContent = "⚡ Server 1";
      btn1.addEventListener("click", async function () {
        serverContainer.querySelectorAll(".jj-server-btn").forEach(function (b) { b.classList.remove("active"); });
        btn1.classList.add("active");
        if (hasNativeVlcBridge()) {
          closeInAppPlayer();
          await launchServer1Vlc(s1, cleanTitle, meta);
        } else {
          playMovieStream(dualS1.hd, cleanTitle, Object.assign({}, meta || {}, { server: "1", part: "1" }));
        }
      });
      serverContainer.appendChild(btn1);
    }

    if (s2) {
      var btn2 = document.createElement("button");
      btn2.type = "button";
      btn2.className = "jj-server-btn" + (!s1 ? " active" : "");
      btn2.textContent = "🚀 Server 2";
      btn2.addEventListener("click", async function () {
        serverContainer.querySelectorAll(".jj-server-btn").forEach(function (b) { b.classList.remove("active"); });
        btn2.classList.add("active");
        if (hasNativeEmbedSniffer()) {
          closeInAppPlayer();
          await launchServer2Direct(s2, cleanTitle, meta);
        } else {
          playMovieStream(s2, cleanTitle, Object.assign({}, meta || {}, { server: "2" }));
        }
      });
      serverContainer.appendChild(btn2);
    }

    if (s1) {
      if (hasNativeVlcBridge()) {
        var stage = document.getElementById("jjPlayerStage");
        if (stage) {
          stage.innerHTML =
            '<div style="height:100%;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:12px;padding:20px;text-align:center;">' +
              '<button type="button" id="jjLaunchVlcBtn" style="background:linear-gradient(135deg,#ff2450,#ff6b00);border:none;color:#fff;font-size:15px;font-weight:800;padding:12px 24px;border-radius:10px;cursor:pointer;">▶ Play in JJ Player</button>' +
              '<span style="color:#94a3b8;font-size:12px;">Or tap <b>Server 2</b> above</span>' +
            '</div>';
          var vBtn = document.getElementById("jjLaunchVlcBtn");
          if (vBtn) {
            vBtn.addEventListener("click", async function () {
              closeInAppPlayer();
              await launchServer1Vlc(s1, cleanTitle, meta);
            });
            if (isTvAppMode()) setTimeout(function () { vBtn.focus(); }, 60);
          }
        }
      } else {
        playMovieStream(dualS1.hd, cleanTitle, Object.assign({}, meta || {}, { server: "1", part: "1" }));
      }
    } else if (s2) {
      playMovieStream(s2, cleanTitle, Object.assign({}, meta || {}, { server: "2" }));
    }
  }

  async function playMovieStream(rawUrl, title, meta) {
    var stage = document.getElementById("jjPlayerStage");
    if (!stage) return;
    stage.innerHTML = '<div style="color:#cbd5e1;padding:30px;text-align:center;font-size:13px;">⚡ Loading stream...</div>';

    var url = "";
    try {
      url = await resolvePlayableUrl(rawUrl, meta);
    } catch (err) {
      stage.innerHTML = '<div style="color:#f87171;padding:20px;text-align:center;font-size:13px;">Stream Error: ' + escapeHTML(err.message) + '</div>';
      return;
    }

    if (!isDirectVideoFile(url)) {
      url = normalizeStreamUrl(url);
    }

    currentActiveStreamUrl = url;
    stage.innerHTML = "";

    if (hasNativeVlcBridge() && isDirectVideoFile(url)) {
      var audioTracks = await fetchExtraAudioTracks(meta);
      closeInAppPlayer();
      launchNativeVlc(url, "", title || currentActiveMovieTitle, audioTracks, meta);
      return;
    }

    if (hasNativeEmbedSniffer() && !isDirectVideoFile(url)) {
      closeInAppPlayer();
      launchNativeEmbedSniffer(url, title || currentActiveMovieTitle);
      return;
    }

    if (isDirectVideoFile(url)) {
      var video = document.createElement("video");
      video.id = "vlcInAppPlayer";
      video.controls = true;
      video.autoplay = true;
      video.playsInline = true;
      video.setAttribute("controlsList", "nodownload");
      video.style.cssText = "width:100%;height:100%;background:#000;object-fit:contain;";
      video.src = url;

      video.addEventListener("loadedmetadata", function () {
        var saved = getSavedVideoResumeTime(currentActiveResumeKey);
        if (saved > 3) try { video.currentTime = saved; } catch (e) {}
      });

      video.addEventListener("timeupdate", function () {
        if (Math.floor(video.currentTime) % 4 === 0) saveVideoResumeTime(video, currentActiveResumeKey);
      });

      stage.appendChild(video);
      video.play().catch(function () {});
    } else {
      var iframe = document.createElement("iframe");
      iframe.id = "vlcInAppIframe";
      iframe.src = url;
      iframe.allowFullscreen = true;
      iframe.setAttribute("webkitallowfullscreen", "true");
      iframe.setAttribute("mozallowfullscreen", "true");
      iframe.setAttribute("referrerpolicy", "origin");
      iframe.setAttribute("allow", "autoplay; fullscreen; picture-in-picture; encrypted-media; screen-wake-lock");
      iframe.style.cssText = "width:100%;height:100%;border:0;";
      stage.appendChild(iframe);
    }
  }

  function closeInAppPlayer(fromPopState) {
    var vid = document.getElementById("vlcInAppPlayer");
    if (vid) {
      saveVideoResumeTime(vid, currentActiveResumeKey);
      try { vid.pause(); vid.src = ""; } catch (e) {}
    }
    exitTrueFullscreen();
    var modal = document.getElementById("inAppVideoModal");
    var stage = document.getElementById("jjPlayerStage");
    if (stage) stage.innerHTML = "";
    if (modal) modal.style.display = "none";
    if (!fromPopState && history.state && history.state.jjPlayerOpen) {
      try { history.back(); } catch (e) {}
    }
    if (isTvAppMode()) focusInitialTvElement();
  }

  window.openMoviePlayerById = openMoviePlayerById;
  window.openServerSelection = openServerSelection;
  window.closeInAppPlayer = closeInAppPlayer;
  window.togglePlayerFullscreen = togglePlayerFullscreen;

  // ---------- Inject Player Modal & Episode Styles ----------
  (function injectPlayerStyles() {
    if (document.getElementById("jjPlayerStyles")) return;
    var st = document.createElement("style");
    st.id = "jjPlayerStyles";
    st.textContent =
      ".jj-player-modal-overlay{position:fixed;inset:0;background:rgba(4,8,16,.98);z-index:10000;justify-content:center;align-items:center;padding:12px;}" +
      ".jj-player-modal-box{width:100%;max-width:920px;background:#0d1526;border:1px solid rgba(255,36,80,.3);border-radius:14px;padding:14px;display:flex;flex-direction:column;}" +
      ".jj-player-header{display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:10px;}" +
      ".jj-player-title-wrap{display:flex;align-items:center;gap:8px;min-width:0;flex:1;}" +
      ".jj-vlc-badge{background:#ff6b00;color:#fff;font-size:9px;font-weight:800;padding:3px 6px;border-radius:4px;}" +
      ".jj-player-title{color:#f8fafc;font-size:15px;font-weight:700;margin:0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}" +
      ".jj-player-close{background:rgba(255,255,255,.12);border:none;color:#fff;font-size:22px;width:32px;height:32px;border-radius:8px;cursor:pointer;}" +
      ".jj-server-bar{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:10px;}" +
      ".jj-server-btn{background:#162238;border:1px solid rgba(255,255,255,.14);color:#cbd5e1;font-size:11px;font-weight:700;padding:6px 14px;border-radius:6px;cursor:pointer;}" +
      ".jj-server-btn.active{background:#ff2450;border-color:#ff2450;color:#fff;}" +
      ".jj-player-stage{width:100%;aspect-ratio:16/9;background:#000;border-radius:8px;overflow:hidden;position:relative;}" +
      ".jj-episodes-wrap{margin:12px 0 14px;padding:14px;background:#141824;border:1px solid rgba(255,255,255,.08);border-radius:12px;}" +
      ".jj-episodes-head{color:#fff;font-weight:800;font-size:14px;margin-bottom:10px;}" +
      ".jj-season-tabs{display:flex;gap:6px;overflow-x:auto;margin-bottom:10px;}" +
      ".jj-season-btn{flex-shrink:0;background:#1c2132;border:1px solid rgba(255,255,255,.12);color:#cbd5e1;font-size:11.5px;font-weight:700;padding:6px 14px;border-radius:8px;cursor:pointer;}" +
      ".jj-season-btn.active{background:#ffffff;border-color:#ffffff;color:#0b0d14;}" +
      ".jj-ep-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(130px,1fr));gap:8px;}" +
      ".jj-ep-btn{display:flex;flex-direction:column;align-items:flex-start;gap:2px;background:#ffffff;color:#0b0d14;border:none;border-radius:9px;padding:10px 12px;cursor:pointer;}" +
      ".jj-ep-btn.disabled{background:#1c2132;color:#64748b;cursor:not-allowed;}" +
      ".jj-ep-num{font-size:12px;font-weight:800;}" +
      ".jj-ep-sub{font-size:10px;opacity:.75;max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;}";
    document.head.appendChild(st);
  })();

  // ---------- Bottom Tab Navigation ----------
  function switchBottomTab(tabName) {
    activeBottomTab = tabName || "home";
    var homeEl = document.getElementById("mainContentWrapper");
    var updatesEl = document.getElementById("updatesTabSection");
    var searchEl = document.getElementById("searchResultsSection");
    var spaceEl = document.getElementById("mySpaceSection");

    if (homeEl) homeEl.style.display = activeBottomTab === "home" ? "block" : "none";
    if (updatesEl) updatesEl.style.display = activeBottomTab === "updates" ? "block" : "none";
    if (searchEl) searchEl.style.display = activeBottomTab === "search" ? "block" : "none";
    if (spaceEl) spaceEl.style.display = activeBottomTab === "myspace" ? "block" : "none";

    document.querySelectorAll(".jj-bnav-item").forEach(function (btn) {
      btn.classList.toggle("active", btn.getAttribute("data-tab") === activeBottomTab);
    });

    if (activeBottomTab === "updates") {
      renderUpdatesTab(updatesFilterType);
    } else if (activeBottomTab === "search") {
      handleLiveSearch();
      if (searchInput) setTimeout(function () { searchInput.focus(); }, 120);
    } else if (activeBottomTab === "myspace") {
      renderMySpaceTab();
    }
    window.scrollTo({ top: 0, behavior: "instant" });
    if (isTvAppMode() && activeBottomTab !== "search") {
      setTimeout(focusInitialTvElement, 60);
    }
  }
  window.switchBottomTab = switchBottomTab;

  function renderUpdatesTab(filterType, btnEl) {
    updatesFilterType = filterType || "all";
    if (btnEl) {
      document.querySelectorAll("#updatesTabSection .jj-pill-btn").forEach(function (b) { b.classList.remove("active"); });
      btnEl.classList.add("active");
    }
    var grid = document.getElementById("updatesGrid");
    if (!grid) return;
    var list = movies.filter(function (m) {
      if (updatesFilterType === "series") return isSeries(m);
      if (updatesFilterType === "movie") return !isSeries(m);
      return true;
    }).slice(0, 36);
    grid.innerHTML = "";
    list.forEach(function (m) { grid.appendChild(createMovieCard(m)); });
    if (!list.length) grid.innerHTML = '<p class="empty-message" style="grid-column:1/-1;">No titles available yet.</p>';
  }
  window.renderUpdatesTab = renderUpdatesTab;

  function renderMySpaceTab() {
    var ids = getStoredIdSet(WATCHLIST_KEY);
    var wlMovies = ids.map(function (id) {
      return movies.find(function (m) { return String(m.id) === id; });
    }).filter(Boolean);

    var grid = document.getElementById("mySpaceWatchlistGrid");
    var cnt = document.getElementById("mySpaceWatchlistCount");
    var emptyEl = document.getElementById("mySpaceEmpty");
    var statsEl = document.getElementById("mySpaceStats");

    if (statsEl) {
      var ratedCount = getStoredIdSet(RATED_KEY).length;
      statsEl.textContent = wlMovies.length + " Watchlist · " + ratedCount + " Liked · " + movies.length + " Total Titles";
    }
    if (cnt) cnt.textContent = wlMovies.length + (wlMovies.length === 1 ? " title" : " titles");
    if (grid) {
      grid.innerHTML = "";
      wlMovies.forEach(function (m) { grid.appendChild(createMovieCard(m)); });
    }
    if (emptyEl) emptyEl.hidden = wlMovies.length > 0;
  }

  // ---------- Movies Data & Rendering ----------
  function populateDynamicCategoryChips() {
    var menu = document.getElementById("categoryMenu");
    if (!menu) return;
    var existing = {};
    menu.querySelectorAll(".menu-btn").forEach(function (b) {
      existing[b.textContent.trim().toLowerCase()] = true;
    });
    movies.forEach(function (m) {
      var cat = String(m.category || "").trim();
      if (!cat) return;
      var key = cat.toLowerCase();
      if (existing[key]) return;
      existing[key] = true;
      var btn = document.createElement("button");
      btn.type = "button";
      btn.className = "menu-btn";
      btn.textContent = cat;
      btn.addEventListener("click", function () { window.filterByCustomCategory(cat, btn); });
      menu.appendChild(btn);
    });
  }

  function applyMoviesData(data) {
    var mapped = (Array.isArray(data) ? data : []).map(function (item) {
      return {
        id: item.id,
        title: item.title || "Untitled",
        year: item.release_year || "",
        runtime: item.runtime || "",
        category: item.category || "",
        type: String(item.content_type || "movie").toLowerCase() === "series" ? "series" : "movie",
        poster: item.poster_url || "",
        description: item.description || "",
        pinned: item.is_pinned === true,
        pinLabel: String(item.pin_label || "").trim(),
        trailer: safeURL(item.trailer_url || ""),
        stream1: String(item.stream_url_1 || "").trim(),
        stream2: String(item.stream_url_2 || "").trim(),
        audioBadge: String(item.audio_badge || "").trim(),
        printQuality: String(item.print_quality || "").trim(),
        screenshots: parseScreenshotsList(item.screenshots || item.screenshots_text || ""),
        createdAt: item.created_at || ""
      };
    });

    movies = isTvAppMode() ? mapped.filter(hasWatchOnlineOption) : mapped;

    populateDynamicCategoryChips();
    renderShowcaseCarousel();
    renderWatchlistShelf();
    renderPinnedShelf();
    renderRecentUpdatesShelf();
    renderMovies();

    if (isTvAppMode()) {
      setTimeout(focusInitialTvElement, 120);
    }

    var qid = new URLSearchParams(window.location.search).get("movie");
    if (qid) showMovieDetails(qid);

    loadMessages();
  }
  window.applyMoviesData = applyMoviesData;

  function loadMovies() {
    if (movieCount) movieCount.textContent = "Loading...";
    fetchFromApi("movies")
      .then(function (data) {
        try { localStorage.setItem(MOVIES_CACHE_KEY, JSON.stringify(data)); } catch (e) {}
        hideOfflineBar();
        applyMoviesData(data);
      })
      .catch(function () {
        try {
          var cached = JSON.parse(localStorage.getItem(MOVIES_CACHE_KEY) || "null");
          if (Array.isArray(cached) && cached.length) {
            applyMoviesData(cached);
            showOfflineScreen(false);
            return;
          }
        } catch (e) {}
        if (movieCount) movieCount.textContent = "Unable to load";
        showOfflineScreen(true);
      });
  }

  function renderShowcaseCarousel() {
    var bannerContainer = document.getElementById("bannerCarousel");
    var dotsContainer = document.getElementById("bannerDots");
    if (!bannerContainer) return;
    var pinnedList = movies.filter(function (m) { return m.pinned === true; });
    var showpiece = (pinnedList.length > 0 ? pinnedList : movies).slice(0, 6);
    if (!showpiece.length) return;

    bannerContainer.innerHTML = showpiece.map(function (movie, index) {
      var printInfo = getPrintInfo(movie);
      var tagBadge = printInfo.isPreDvd ? printInfo.cardBadge : (getMoviePinLabel(movie) || (isSeries(movie) ? "SERIES" : "FEATURED"));
      var posterSrc = getAdaptivePosterUrl(movie.poster, true);
      var hasStream = !isSeries(movie) && Boolean(movie.stream1 || movie.stream2);
      var inWl = isInWatchlist(movie.id);
      return (
        '<div class="banner-slide ' + (index === 0 ? "active" : "") + '">' +
          '<div class="banner-backdrop">' +
            '<img src="' + escapeHTML(posterSrc) + '" alt="' + escapeHTML(movie.title) + '" class="banner-bg-img">' +
            '<div class="banner-vignette"></div>' +
          '</div>' +
          '<div class="banner-overlay-content">' +
            '<div class="banner-badge-group">' +
              '<span class="banner-badge-tag ' + (printInfo.isPreDvd ? "predvd" : "crimson") + '">' + escapeHTML(tagBadge) + '</span>' +
              '<span class="banner-badge-tag">' + escapeHTML(movie.year || "2026") + '</span>' +
              (movie.runtime ? '<span class="banner-badge-tag">' + escapeHTML(movie.runtime) + '</span>' : '') +
              (movie.category ? '<span class="banner-badge-tag">' + escapeHTML(movie.category) + '</span>' : '') +
            '</div>' +
            '<h1 class="banner-title">' + escapeHTML(movie.title) + '</h1>' +
            '<p class="banner-desc">' + escapeHTML(movie.description || "Stream in HD on JJ Movies.") + '</p>' +
            '<div class="banner-action-row">' +
              (hasStream
                ? '<button type="button" onclick="openMoviePlayerById(\'' + escapeHTML(movie.id) + '\')" class="btn-banner-primary">▶ Watch Now</button>'
                : '<button type="button" onclick="showMovieDetails(\'' + escapeHTML(movie.id) + '\')" class="btn-banner-primary">▶ View Details</button>') +
              '<button type="button" onclick="toggleWatchlist(\'' + escapeHTML(movie.id) + '\', this)" class="btn-banner-secondary" aria-label="Watchlist">' + (inWl ? '✓' : '+') + '</button>' +
            '</div>' +
          '</div>' +
        '</div>'
      );
    }).join("");

    if (dotsContainer) {
      dotsContainer.innerHTML = showpiece.map(function (_, idx) {
        return '<span class="banner-dot' + (idx === 0 ? " active" : "") + '"></span>';
      }).join("");
    }

    if (carouselInterval) clearInterval(carouselInterval);
    var currentSlide = 0;
    carouselInterval = setInterval(function () {
      var slides = bannerContainer.querySelectorAll(".banner-slide");
      var dots = dotsContainer ? dotsContainer.querySelectorAll(".banner-dot") : [];
      if (slides.length <= 1) return;
      slides[currentSlide].classList.remove("active");
      if (dots[currentSlide]) dots[currentSlide].classList.remove("active");
      currentSlide = (currentSlide + 1) % slides.length;
      slides[currentSlide].classList.add("active");
      if (dots[currentSlide]) dots[currentSlide].classList.add("active");
    }, 5200);
  }

  function createMovieCard(movie) {
    var printInfo = getPrintInfo(movie);
    var card = document.createElement("article");
    card.className = "movie-card";
    if (isTvAppMode()) card.setAttribute("tabindex", "0");
    card.addEventListener("click", function () { showMovieDetails(movie.id); });

    var wrapper = document.createElement("div");
    wrapper.className = "card-poster-wrapper";

    var badgeLeft = document.createElement("div");
    badgeLeft.className = "card-badge-top-left" + (printInfo.isPreDvd ? " predvd" : "");
    badgeLeft.textContent = printInfo.cardBadge;

    var badgeRight = document.createElement("div");
    badgeRight.className = "card-badge-top-right";
    badgeRight.textContent = movie.year || "2026";

    wrapper.appendChild(badgeLeft);
    wrapper.appendChild(badgeRight);

    var image = document.createElement("img");
    image.className = "poster";
    image.alt = movie.title;
    image.loading = "lazy";
    image.decoding = "async";
    image.onerror = function () { handleMissingPoster(image, movie.title); };
    var adaptiveSrc = getAdaptivePosterUrl(movie.poster, false);
    if (adaptiveSrc) image.src = adaptiveSrc;
    else handleMissingPoster(image, movie.title);

    wrapper.appendChild(image);
    card.appendChild(wrapper);

    var info = document.createElement("div");
    info.className = "movie-info";

    var title = document.createElement("h3");
    title.textContent = movie.title;
    info.appendChild(title);
    card.appendChild(info);

    return card;
  }

  function renderWatchlistShelf() {
    var sec = document.getElementById("jjWatchlistShelf");
    var row = document.getElementById("jjWatchlistRow");
    var cnt = document.getElementById("jjWatchlistCount");
    if (!sec || !row) return;
    var ids = getStoredIdSet(WATCHLIST_KEY);
    var wl = ids.map(function (id) {
      return movies.find(function (m) { return String(m.id) === id; });
    }).filter(Boolean);
    if (!wl.length) { sec.style.display = "none"; return; }
    sec.style.display = "block";
    if (cnt) cnt.textContent = wl.length + (wl.length === 1 ? " title" : " titles");
    row.innerHTML = "";
    wl.forEach(function (m) { row.appendChild(createMovieCard(m)); });
  }

  function renderPinnedShelf() {
    var sec = document.getElementById("jjPinnedSection");
    var row = document.getElementById("jjPinnedRow");
    var cnt = document.getElementById("jjPinnedCount");
    if (!sec || !row) return;
    var pinned = movies.filter(function (m) { return m.pinned === true; });
    if (!pinned.length) { sec.style.display = "none"; return; }
    sec.style.display = "block";
    if (cnt) cnt.textContent = pinned.length + (pinned.length === 1 ? " title" : " titles");
    row.innerHTML = "";
    pinned.forEach(function (m) { row.appendChild(createMovieCard(m)); });
  }

  function renderRecentUpdatesShelf() {
    var sec = document.getElementById("jjRecentUpdatesSection");
    var row = document.getElementById("jjRecentUpdatesRow");
    var cnt = document.getElementById("jjRecentCount");
    if (!sec || !row) return;
    var recent = movies.slice(0, 12);
    if (!recent.length) { sec.style.display = "none"; return; }
    sec.style.display = "block";
    if (cnt) cnt.textContent = "Latest " + recent.length;
    row.innerHTML = "";
    recent.forEach(function (m) { row.appendChild(createMovieCard(m)); });
  }

  function matchesFilters(movie) {
    var selectedCategory = genreFilter ? genreFilter.value.toLowerCase().trim() : "all";
    var movieCategory = (movie.category || "").toLowerCase().trim();
    return selectedCategory === "all" || movieCategory === selectedCategory;
  }

  function renderMovies() {
    if (!movieGrid) return;
    var filtered = movies.filter(matchesFilters);
    movieGrid.innerHTML = "";
    filtered.forEach(function (movie) { movieGrid.appendChild(createMovieCard(movie)); });
    if (movieCount) movieCount.textContent = filtered.length + (filtered.length === 1 ? " title" : " titles");
    if (emptyMessage) emptyMessage.hidden = filtered.length !== 0;
  }
  window.renderMovies = renderMovies;

  function handleLiveSearch() {
    var search = searchInput ? searchInput.value.trim().toLowerCase() : "";
    var searchGrid = document.getElementById("searchGrid");
    var clearBtn = document.getElementById("clearSearchBtn");
    var countEl = document.getElementById("searchResultCount");
    var titleEl = document.getElementById("searchResultsTitle");

    if (clearBtn) clearBtn.style.display = search ? "block" : "none";

    var matches = search
      ? movies.filter(function (m) {
          return (m.title || "").toLowerCase().includes(search) ||
            (m.description || "").toLowerCase().includes(search) ||
            (m.category || "").toLowerCase().includes(search) ||
            String(m.year || "").includes(search);
        })
      : movies.slice(0, 18);

    if (searchGrid) {
      searchGrid.innerHTML = "";
      matches.forEach(function (m) { searchGrid.appendChild(createMovieCard(m)); });
      if (!matches.length) searchGrid.innerHTML = '<p class="empty-message" style="grid-column:1/-1;">No movies found.</p>';
    }
    if (countEl) countEl.textContent = search ? (matches.length + " found") : "Popular";
    if (titleEl) titleEl.textContent = search ? ('Results for "' + search + '"') : "Trending Searches";
  }

  function clearLiveSearch() {
    if (searchInput) {
      searchInput.value = "";
      handleLiveSearch();
      searchInput.focus();
    }
  }
  window.clearLiveSearch = clearLiveSearch;

  // ---------- Series Episodes ----------
  async function loadEpisodes(movie) {
    var box = document.getElementById("modalEpisodesContainer");
    if (!box) return;
    try {
      var eps = await fetchFromApi("episodes", { movie_id: movie.id });
      if (!Array.isArray(eps) || !eps.length) {
        box.innerHTML = '<div class="jj-coming-soon-box"><div class="jj-coming-soon-title">⏳ Coming Soon</div><div class="jj-coming-soon-sub">Episodes will be added shortly.</div></div>';
        return;
      }

      if (isTvAppMode()) {
        syncSeriesEpisodesToNative(movie.title, eps, "");
      }

      var seasons = [];
      eps.forEach(function (e) {
        var n = Number(e.season_number) || 1;
        if (seasons.indexOf(n) === -1) seasons.push(n);
      });
      seasons.sort(function (a, b) { return a - b; });
      var activeSeason = seasons[0];

      var firstEp = eps.find(function (e) { return Boolean(e.stream_url_1 || e.stream_url_2); });
      if (firstEp && firstEp.stream_url_1) {
        var dEp = splitDualLinks(firstEp.stream_url_1);
        prefetchStreamToken(dEp.hd, { id: movie.id, episodeId: firstEp.id, server: "1", part: "1" }).catch(function () {});
        if (dEp.saver || isOpaqueStreamRef(firstEp.stream_url_1)) {
          prefetchStreamToken(dEp.saver || firstEp.stream_url_1, { id: movie.id, episodeId: firstEp.id, server: "1", part: "2" }).catch(function () {});
        }
        fetchExtraAudioTracks({ id: movie.id, episodeId: firstEp.id }).catch(function () {});
      }

      function draw() {
        var tabs = '<div class="jj-season-tabs">' + seasons.map(function (n) {
          return '<button type="button" class="jj-season-btn' + (n === activeSeason ? " active" : "") + '" data-season="' + n + '">Season ' + n + '</button>';
        }).join("") + '</div>';
        var list = eps.filter(function (e) { return (Number(e.season_number) || 1) === activeSeason; });
        var grid = list.map(function (e) {
          var playable = Boolean(e.stream_url_1 || e.stream_url_2);
          return '<button type="button" class="jj-ep-btn' + (playable ? "" : " disabled") + '" data-ep="' + escapeHTML(e.id) + '"' + (playable ? "" : " disabled") + '>' +
            '<span class="jj-ep-num">▶ Episode ' + escapeHTML(e.episode_number) + '</span>' +
            (e.title ? '<span class="jj-ep-sub">' + escapeHTML(e.title) + '</span>' : '') +
          '</button>';
        }).join("");
        box.innerHTML = tabs + '<div class="jj-ep-grid">' + grid + '</div>';

        if (isTvAppMode()) {
          var firstPlayable = box.querySelector(".jj-ep-btn:not(.disabled)");
          if (firstPlayable) setTimeout(function () { firstPlayable.focus(); }, 40);
        }

        box.querySelectorAll(".jj-season-btn").forEach(function (b) {
          b.addEventListener("click", function () { activeSeason = Number(b.getAttribute("data-season")); draw(); });
        });
        box.querySelectorAll(".jj-ep-btn:not(.disabled)").forEach(function (b) {
          b.addEventListener("click", function () {
            var ep = eps.find(function (x) { return String(x.id) === b.getAttribute("data-ep"); });
            if (!ep) return;
            var label = movie.title + " • S" + (Number(ep.season_number) || 1) + " • Episode " + ep.episode_number;
            openServerSelection(label, ep.stream_url_1, ep.stream_url_2, {
              id: movie.id,
              episodeId: ep.id,
              seriesTitle: movie.title,
              episodes: eps
            });
          });
        });
      }
      draw();
    } catch (err) {
      box.innerHTML = '<p style="color:#ef4444;font-size:12px;text-align:center;">Unable to load episodes.</p>';
    }
  }

  // ---------- Telegram Downloads Bottom Sheet (Mobile/Web Only) ----------
  function openDownloadSheet() {
    if (isTvAppMode()) return;
    var backdrop = document.getElementById("jjDownloadSheetBackdrop");
    var body = document.getElementById("jjDlSheetBody");
    var titleEl = document.getElementById("jjDlSheetTitle");
    if (!backdrop || !body) return;

    var movie = movies.find(function (m) { return String(m.id) === String(currentDetailMovieId); });
    if (titleEl) titleEl.textContent = movie ? (movie.title + " — Downloads") : "Telegram Downloads";

    if (!currentDetailVersionsLoaded) {
      body.innerHTML = '<p style="color:#94a3b8;font-size:13px;text-align:center;padding:20px 0;">Loading Telegram files...</p>';
    } else if (!currentDetailVersions.length) {
      body.innerHTML =
        '<div class="jj-coming-soon-box">' +
          '<div class="jj-coming-soon-title">Telegram Downloads Coming Soon</div>' +
          '<div class="jj-coming-soon-sub">Quality prints will be added to @' + escapeHTML(TELEGRAM_BOT_USERNAME) + ' shortly.</div>' +
        '</div>';
    } else {
      body.innerHTML = '<div class="version-list-grid">' + currentDetailVersions.map(function (v) {
        var botURL = v.bot_url ? safeURL(v.bot_url) : buildTelegramBotStartUrl(v.id);
        return (
          '<div class="version-tile">' +
            '<div class="version-tile-info">' +
              '<span class="version-quality-title">💾 ' + escapeHTML(v.quality || "HD") + '</span>' +
              '<span class="version-audio-sub">Audio: ' + escapeHTML(v.audio_language || "Telugu") + '</span>' +
            '</div>' +
            '<a class="btn-tele-bot" href="' + escapeHTML(botURL) + '" target="_blank" rel="noopener noreferrer">⚡ Get Files</a>' +
          '</div>'
        );
      }).join("") + '</div>';
    }

    backdrop.hidden = false;
  }
  window.openDownloadSheet = openDownloadSheet;

  function closeDownloadSheet() {
    var backdrop = document.getElementById("jjDownloadSheetBackdrop");
    if (backdrop) backdrop.hidden = true;
  }
  window.closeDownloadSheet = closeDownloadSheet;

  var dlBackdropEl = document.getElementById("jjDownloadSheetBackdrop");
  if (dlBackdropEl) {
    dlBackdropEl.addEventListener("click", function (e) {
      if (e.target === dlBackdropEl) closeDownloadSheet();
    });
  }

  function shareMovie(movieId) {
    var movie = movies.find(function (m) { return String(m.id) === String(movieId); });
    if (!movie) return;
    var shareUrl = window.location.origin + window.location.pathname + "?movie=" + encodeURIComponent(movie.id);
    var shareText = "🍿 Watch " + movie.title + " on JJ Movies: " + shareUrl;
    if (navigator.share) {
      navigator.share({ title: movie.title, text: "Watch " + movie.title + " on JJ Movies", url: shareUrl }).catch(function () {});
    } else {
      window.open("https://api.whatsapp.com/send?text=" + encodeURIComponent(shareText), "_blank", "noopener,noreferrer");
    }
  }
  window.shareMovie = shareMovie;

  function getRelatedMovies(movie) {
    var cat = (movie.category || "").toLowerCase().trim();
    var sameCat = [];
    var others = [];
    movies.forEach(function (m) {
      if (String(m.id) === String(movie.id)) return;
      if (cat && (m.category || "").toLowerCase().trim() === cat) sameCat.push(m);
      else others.push(m);
    });
    return sameCat.concat(others).slice(0, 9);
  }

  // ---------- Full-Screen Movie Details ----------
  async function showMovieDetails(movieId) {
    if (window.__JJ_APP_BLOCKED) return;
    var movie = movies.find(function (item) { return String(item.id) === String(movieId); });
    if (!movie) return;

    currentDetailMovieId = movie.id;
    currentDetailVersions = [];
    currentDetailVersionsLoaded = false;

    var tvMode = isTvAppMode();
    var heroSrc = getAdaptivePosterUrl(movie.poster, true);
    var trailerLink = movie.trailer || ("https://www.youtube.com/results?search_query=" + encodeURIComponent(movie.title + " trailer"));
    var seriesMode = isSeries(movie);
    var hasStream = Boolean(movie.stream1 || movie.stream2);
    var inWl = isInWatchlist(movie.id);
    var liked = isRated(movie.id);
    var printInfo = getPrintInfo(movie);

    var primaryCtaHTML = "";
    if (!seriesMode && hasStream) {
      primaryCtaHTML =
        '<button type="button" id="jjDetailWatchBtn" onclick="openMoviePlayerById(\'' + escapeHTML(movie.id) + '\')" class="hs-watch-now-btn">' +
          '<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><path d="M8 5v14l11-7z"/></svg>' +
          '<span>Watch Now</span>' +
        '</button>';
    } else if (!seriesMode && !hasStream && !tvMode) {
      primaryCtaHTML =
        '<button type="button" onclick="openDownloadSheet()" class="hs-watch-now-btn coming-soon">' +
          '<span>⏳ Stream Coming Soon • Check Downloads</span>' +
        '</button>';
    }

    var episodesHTML = seriesMode
      ? '<div class="jj-episodes-wrap"><div class="jj-episodes-head">Episodes</div><div id="modalEpisodesContainer"><p style="color:#94a3b8;font-size:12px;">Loading episodes...</p></div></div>'
      : "";

    var screenshotsHTML = "";
    if (movie.screenshots && movie.screenshots.length) {
      screenshotsHTML =
        '<div class="jj-screenshots-wrap">' +
          '<h3 class="jj-screenshots-title">Screenshots</h3>' +
          '<div class="jj-screenshots-stack">' +
            movie.screenshots.map(function (src) {
              return '<img class="jj-screenshot-img" src="' + escapeHTML(src) + '" alt="Screenshot" loading="lazy">';
            }).join("") +
          '</div>' +
        '</div>';
    }

    var genreParts = [];
    if (movie.category) genreParts.push(movie.category);
    genreParts.push(seriesMode ? "Web Series" : "Movie");
    genreParts.push(printInfo.genreTag);

    var genreHTML = genreParts.map(function (g) {
      return '<span>' + escapeHTML(g) + '</span>';
    }).join('<span class="hs-genre-sep">|</span>');

    var actionButtonsHTML =
      '<button type="button" class="hs-action-btn' + (inWl ? " active" : "") + '" onclick="toggleWatchlist(\'' + escapeHTML(movie.id) + '\', this)">' +
        '<svg viewBox="0 0 24 24" width="22" height="22">' +
          (inWl
            ? '<path d="M20 6L9 17l-5-5" stroke="currentColor" stroke-width="2.4" fill="none" stroke-linecap="round" stroke-linejoin="round"/>'
            : '<path d="M12 5v14M5 12h14" stroke="currentColor" stroke-width="2.2" fill="none" stroke-linecap="round"/>') +
        '</svg>' +
        '<span>' + (inWl ? "In Watchlist" : "Watchlist") + '</span>' +
      '</button>' +

      (!tvMode
        ? '<button type="button" class="hs-action-btn" onclick="shareMovie(\'' + escapeHTML(movie.id) + '\')">' +
            '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2">' +
              '<path d="M15 5l5 5-5 5M20 10H9a5 5 0 0 0-5 5v4" stroke-linecap="round" stroke-linejoin="round"/>' +
            '</svg>' +
            '<span>Share</span>' +
          '</button>' +
          '<button type="button" class="hs-action-btn" id="hsDownloadActionBtn" onclick="openDownloadSheet()">' +
            '<div class="hs-dl-badge-dot">' +
              '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2">' +
                '<path d="M12 4v12m0 0l-5-5m5 5l5-5M5 20h14" stroke-linecap="round" stroke-linejoin="round"/>' +
              '</svg>' +
              '<span id="hsDlCountBadge" class="hs-dl-count-badge" style="display:none;">0</span>' +
            '</div>' +
            '<span>Download</span>' +
          '</button>'
        : '') +

      '<button type="button" class="hs-action-btn' + (liked ? " active" : "") + '" onclick="toggleRateMovie(\'' + escapeHTML(movie.id) + '\', this)">' +
        '<svg viewBox="0 0 24 24" width="22" height="22" fill="' + (liked ? "currentColor" : "none") + '" stroke="currentColor" stroke-width="2">' +
          '<path d="M12 20.5l-1.45-1.32C5.4 14.36 2 11.28 2 7.5 2 4.42 4.42 2 7.5 2c1.74 0 3.41.81 4.5 2.09C13.09 2.81 14.76 2 16.5 2 19.58 2 22 4.42 22 7.5c0 3.78-3.4 6.86-8.55 11.68L12 20.5z"/>' +
        '</svg>' +
        '<span>' + (liked ? "Rated" : "Rate") + '</span>' +
      '</button>';

    modalDetails.innerHTML =
      '<div class="hs-hero-banner">' +
        '<img id="modalPosterImg" class="hs-hero-img" src="' + escapeHTML(heroSrc) + '" alt="' + escapeHTML(movie.title) + '">' +
        '<div class="hs-hero-fade"></div>' +
      '</div>' +
      '<div class="hs-detail-body">' +
        '<div class="hs-title-block">' +
          '<h2 class="hs-detail-title">' + escapeHTML(movie.title) + '</h2>' +
          '<div id="hsAudioHighlight" class="hs-audio-highlight' + (printInfo.isPreDvd ? " predvd" : "") + '">' + escapeHTML(printInfo.detailHighlight) + '</div>' +
          '<div class="hs-meta-strip">' +
            '<span>' + escapeHTML(movie.year || "2026") + '</span>' +
            '<span class="hs-ua-pill">U/A 13+</span>' +
            (movie.runtime ? '<span>• ' + escapeHTML(movie.runtime) + '</span>' : '') +
            '<span>• Multi Audio</span>' +
          '</div>' +
        '</div>' +

        primaryCtaHTML +

        '<div id="hsGenreLine" class="hs-genre-line">' + genreHTML + '</div>' +
        '<p class="hs-desc-text">' + escapeHTML(movie.description || "Stream in high definition on JJ Movies.") + '</p>' +
        '<a href="' + escapeHTML(trailerLink) + '" target="_blank" rel="noopener noreferrer" class="hs-trailer-inline">▶ Watch Trailer</a>' +

        '<div class="hs-action-bar" style="' + (tvMode ? "grid-template-columns:repeat(2,1fr);" : "") + '">' +
          actionButtonsHTML +
        '</div>' +

        episodesHTML +
        screenshotsHTML +

        '<div class="hs-more-section">' +
          '<h3 class="hs-more-title">More Like This</h3>' +
          '<div id="hsMoreLikeThisGrid" class="movie-grid"></div>' +
        '</div>' +
      '</div>';

    var modalImg = document.getElementById("modalPosterImg");
    if (modalImg) {
      modalImg.onerror = function () { handleMissingPoster(modalImg, movie.title); };
      if (!heroSrc) handleMissingPoster(modalImg, movie.title);
    }

    var moreGrid = document.getElementById("hsMoreLikeThisGrid");
    if (moreGrid) {
      var related = getRelatedMovies(movie);
      related.forEach(function (rel) { moreGrid.appendChild(createMovieCard(rel)); });
    }

    var wasHidden = movieModal.hidden;
    movieModal.hidden = false;
    movieModal.scrollTop = 0;
    document.body.style.overflow = "hidden";
    if (wasHidden) {
      try { history.pushState({ jjModalOpen: true }, "", window.location.href); } catch (e) {}
    }

    if (tvMode) {
      var watchBtn = document.getElementById("jjDetailWatchBtn") || document.getElementById("closeModal");
      if (watchBtn) setTimeout(function () { watchBtn.focus(); }, 50);
    }

    if (!seriesMode && hasStream && movie.stream1) {
      var d1 = splitDualLinks(movie.stream1);
      prefetchStreamToken(d1.hd, { id: movie.id, server: "1", part: "1" }).catch(function () {});
      if (d1.saver || isOpaqueStreamRef(movie.stream1)) {
        prefetchStreamToken(d1.saver || movie.stream1, { id: movie.id, server: "1", part: "2" }).catch(function () {});
      }
      fetchExtraAudioTracks({ id: movie.id }).catch(function () {});
    }

    if (seriesMode) loadEpisodes(movie);

    if (tvMode) return;

    try {
      var versions = await fetchFromApi("versions", { movie_id: movieId });
      if (String(currentDetailMovieId) !== String(movieId)) return;
      currentDetailVersions = Array.isArray(versions) ? versions : [];
      currentDetailVersionsLoaded = true;

      var badge = document.getElementById("hsDlCountBadge");
      if (badge && currentDetailVersions.length > 0) {
        badge.textContent = String(currentDetailVersions.length);
        badge.style.display = "inline-block";
      }

      if (!printInfo.isPreDvd && currentDetailVersions.length > 0) {
        var updatedInfo = getPrintInfo(movie, currentDetailVersions);
        if (updatedInfo.isPreDvd) {
          var hl = document.getElementById("hsAudioHighlight");
          if (hl) {
            hl.textContent = updatedInfo.detailHighlight;
            hl.classList.add("predvd");
          }
          var gl = document.getElementById("hsGenreLine");
          if (gl) {
            var parts = [];
            if (movie.category) parts.push(movie.category);
            parts.push(seriesMode ? "Web Series" : "Movie");
            parts.push(updatedInfo.genreTag);
            gl.innerHTML = parts.map(function (g) { return '<span>' + escapeHTML(g) + '</span>'; }).join('<span class="hs-genre-sep">|</span>');
          }
        }
      }

      var sheetBackdrop = document.getElementById("jjDownloadSheetBackdrop");
      if (sheetBackdrop && !sheetBackdrop.hidden) {
        openDownloadSheet();
      }
    } catch (err) {
      currentDetailVersionsLoaded = true;
    }
  }
  window.showMovieDetails = showMovieDetails;

  // ---------- Startup Important Message Popup & Notice Bar ----------
  function extractNoticeButton(rawMsg) {
    var text = String(rawMsg || "");
    var match = text.match(/\n?\|\|BTN:\s*([^|\n]+?)\s*\|\s*(https?:\/\/\S+)\s*$/i);
    if (!match) return { cleanMessage: text.trim(), btnLabel: "", btnUrl: "" };
    var cleanUrl = safeURL(match[2].trim());
    return {
      cleanMessage: text.replace(match[0], "").trim(),
      btnLabel: String(match[1] || "").trim(),
      btnUrl: /^https?:\/\//i.test(cleanUrl) ? cleanUrl : ""
    };
  }

  function pickTargetedImportantMessage(messagesList) {
    if (!Array.isArray(messagesList) || !messagesList.length) return null;
    var inApp = isRunningInsideApk();

    function stripTag(t) {
      return String(t || "").replace(/^\s*\[(WEB|APP|ALL|NOTICE)\]\s*/i, "").trim();
    }

    var targeted = messagesList.find(function (m) {
      var rawTitle = String(m.title || "").trim();
      return inApp ? /^\s*\[APP\]/i.test(rawTitle) : /^\s*\[WEB\]/i.test(rawTitle);
    });

    var chosen = targeted || messagesList.find(function (m) {
      return !/^\s*\[(WEB|APP|NOTICE|TV)\]/i.test(String(m.title || "").trim());
    });

    if (!chosen) return null;
    return Object.assign({}, chosen, {
      title: stripTag(chosen.title) || "JJ Movies Update",
      isAppNotice: inApp
    });
  }

  function renderStartupNoticeModal(msgItem) {
    if (window.__JJ_APP_BLOCKED || isTvAppMode()) return;
    if (!msgItem || !msgItem.title) return;

    var inApp = Boolean(msgItem.isAppNotice);
    var hideKey = "jj_imp_hide_" + (inApp ? "app_" : "web_") + String(msgItem.id || "");
    try {
      var hiddenUntil = Number(localStorage.getItem(hideKey) || 0);
      if (hiddenUntil && Date.now() < hiddenUntil) return;
    } catch (e) {}

    if (document.getElementById("jjStartupNoticeModal")) return;

    if (!document.getElementById("jjNoticeModalStyles")) {
      var st = document.createElement("style");
      st.id = "jjNoticeModalStyles";
      st.textContent =
        ".jj-notice-backdrop{position:fixed;inset:0;background:rgba(4,8,16,.68);backdrop-filter:blur(5px);-webkit-backdrop-filter:blur(5px);z-index:100001;display:flex;align-items:center;justify-content:center;padding:16px;}" +
        ".jj-notice-card{width:100%;max-width:400px;background:#12151f;border:1px solid rgba(255,36,80,.35);border-radius:18px;padding:20px;color:#f8fafc;box-shadow:0 24px 60px rgba(0,0,0,.9);}" +
        ".jj-notice-top{display:flex;align-items:center;justify-content:space-between;margin-bottom:12px;}" +
        ".jj-notice-badge{background:#ff2450;color:#fff;font-size:10px;font-weight:900;letter-spacing:1px;padding:4px 10px;border-radius:999px;}" +
        ".jj-notice-x{background:rgba(255,255,255,.1);border:none;color:#cbd5e1;width:30px;height:30px;border-radius:8px;cursor:pointer;font-size:18px;}" +
        ".jj-notice-title{margin:0 0 8px;font-size:19px;font-weight:800;color:#fff;}" +
        ".jj-notice-body{margin:0 0 14px;font-size:13px;line-height:1.55;color:#cbd5e1;white-space:pre-line;}" +
        ".jj-notice-action{display:flex;align-items:center;justify-content:space-between;padding:12px 14px;background:linear-gradient(135deg,rgba(255,36,80,.2),rgba(255,107,0,.15));border:1px solid rgba(255,36,80,.5);border-radius:12px;text-decoration:none;color:#fff;font-weight:800;font-size:14px;margin-bottom:12px;}" +
        ".jj-notice-foot{display:flex;align-items:center;justify-content:space-between;background:rgba(255,255,255,.04);border-radius:10px;padding:10px 14px;}" +
        ".jj-notice-dismiss{background:none;border:none;color:#e2e8f0;font-weight:700;font-size:13px;cursor:pointer;padding:0;}";
      document.head.appendChild(st);
    }

    var parsedMsg = extractNoticeButton(msgItem.message);
    var fallbackUrl = msgItem.link_url ? safeURL(msgItem.link_url) : "";
    var finalBtnUrl = parsedMsg.btnUrl || (/^https?:\/\//i.test(fallbackUrl) ? fallbackUrl : "");
    var finalBtnLabel = parsedMsg.btnLabel || "Open Link";

    var actionHTML = finalBtnUrl
      ? '<a class="jj-notice-action" href="' + escapeHTML(finalBtnUrl) + '" target="_blank" rel="noopener noreferrer">' +
          '<span>' + escapeHTML(finalBtnLabel) + '</span><span>→</span>' +
        '</a>'
      : "";

    var wrap = document.createElement("div");
    wrap.id = "jjStartupNoticeModal";
    wrap.className = "jj-notice-backdrop";
    wrap.innerHTML =
      '<div class="jj-notice-card">' +
        '<div class="jj-notice-top">' +
          '<span class="jj-notice-badge">📢 IMPORTANT MESSAGE</span>' +
          '<button type="button" class="jj-notice-x" id="jjNoticeCloseX">&times;</button>' +
        '</div>' +
        '<h3 class="jj-notice-title">' + escapeHTML(msgItem.title) + '</h3>' +
        (parsedMsg.cleanMessage ? '<p class="jj-notice-body">' + escapeHTML(parsedMsg.cleanMessage) + '</p>' : '') +
        actionHTML +
        '<div class="jj-notice-foot">' +
          '<button type="button" class="jj-notice-dismiss" id="jjNoticeDismissBtn">Dismiss</button>' +
          '<span style="font-size:11px;color:#64748b;">hide for 7d</span>' +
        '</div>' +
      '</div>';

    function closeNotice(hide7d) {
      if (hide7d) {
        try { localStorage.setItem(hideKey, String(Date.now() + 7 * 24 * 3600 * 1000)); } catch (e) {}
      }
      if (wrap && wrap.parentNode) wrap.remove();
    }

    document.body.appendChild(wrap);
    document.getElementById("jjNoticeCloseX").addEventListener("click", function () { closeNotice(false); });
    document.getElementById("jjNoticeDismissBtn").addEventListener("click", function () { closeNotice(true); });
    wrap.addEventListener("click", function (e) { if (e.target === wrap) closeNotice(false); });
  }
  window.renderStartupNoticeModal = renderStartupNoticeModal;

  function loadMessages() {
    var bar = document.getElementById("jjTopMarqueeBar");
    var track = document.getElementById("jjTopMarqueeTrack");
    var closeBtn = document.getElementById("jjTopMarqueeClose");

    if (closeBtn && !closeBtn.dataset.bound) {
      closeBtn.dataset.bound = "1";
      closeBtn.addEventListener("click", function () {
        if (bar) bar.style.display = "none";
      });
    }

    fetchFromApi("messages")
      .then(function (data) {
        var allPublished = (Array.isArray(data) ? data : []).filter(function (m) {
          return m && m.is_published !== false;
        });

        if (isTvAppMode()) {
          var tvList = allPublished.filter(function (m) {
            return /^\s*\[TV\]/i.test(String(m.title || ""));
          });
          if (!bar || !track || !tvList.length) {
            if (bar) bar.style.display = "none";
            return;
          }
          track.innerHTML = tvList.map(function (m) {
            var cleanTitle = String(m.title || "").replace(/^\s*\[TV\]\s*/i, "").trim();
            var parsed = extractNoticeButton(m.message);
            return (
              '<span class="jj-marquee-item">' +
                '<span>📺 <strong>' + escapeHTML(cleanTitle) + '</strong>' +
                (parsed.cleanMessage ? ': ' + escapeHTML(parsed.cleanMessage) : '') + '</span>' +
              '</span>'
            );
          }).join("");
          bar.style.display = "flex";
          return;
        }

        var published = allPublished.filter(function (m) {
          return !/^\s*\[TV\]/i.test(String(m.title || ""));
        });

        var importantList = published.filter(function (m) {
          return !/^\s*\[NOTICE\]/i.test(String(m.title || ""));
        });
        var popupItem = pickTargetedImportantMessage(importantList);
        if (popupItem && !window.__JJ_APP_BLOCKED) {
          setTimeout(function () { renderStartupNoticeModal(popupItem); }, 1100);
        }

        var noticeList = published.filter(function (m) {
          return /^\s*\[NOTICE\]/i.test(String(m.title || ""));
        });

        if (!bar || !track || !noticeList.length) {
          if (bar) bar.style.display = "none";
          return;
        }

        track.innerHTML = noticeList.map(function (m) {
          var cleanTitle = String(m.title || "").replace(/^\s*\[NOTICE\]\s*/i, "").trim();
          var parsed = extractNoticeButton(m.message);
          var linkHref = parsed.btnUrl || (m.link_url ? safeURL(m.link_url) : "");
          var linkText = parsed.btnLabel || "Open ↗";

          return (
            '<span class="jj-marquee-item">' +
              '<span>📌 <strong>' + escapeHTML(cleanTitle) + '</strong>' +
              (parsed.cleanMessage ? ': ' + escapeHTML(parsed.cleanMessage) : '') + '</span>' +
              (linkHref
                ? '<a class="jj-marquee-item-link" href="' + escapeHTML(linkHref) + '" target="_blank" rel="noopener noreferrer">' + escapeHTML(linkText) + '</a>'
                : '') +
            '</span>'
          );
        }).join("");

        bar.style.display = "flex";
      })
      .catch(function () {});
  }

  // ---------- Settings Sync ----------
  async function initSettings() {
    try {
      var settingsData = await fetchFromApi("settings");
      applyAppDownloadUrlFromSettings(settingsData);
      applyAppControlFromSettings(settingsData);
    } catch (err) {}
  }

  function closeMovieModal(fromPopState) {
    closeDownloadSheet();
    if (movieModal && !movieModal.hidden) {
      movieModal.hidden = true;
      document.body.style.overflow = "";
      if (!fromPopState && history.state && history.state.jjModalOpen) {
        try { history.back(); } catch (e) {}
      }
      if (isTvAppMode()) focusInitialTvElement();
    }
  }

  // ---------- TV Remote D-Pad Spatial Navigation & Back Handler ----------
  function getTvFocusableElements() {
    if (window.__JJ_APP_BLOCKED) {
      return Array.from(document.querySelectorAll("#jjStrictBlockOverlay button, #jjStrictBlockOverlay a"));
    }
    var offScreen = document.getElementById("jjTvOfflineScreen");
    if (offScreen && offScreen.style.display === "flex") {
      return Array.from(offScreen.querySelectorAll("button"));
    }
    var pModal = document.getElementById("inAppVideoModal");
    if (pModal && pModal.style.display === "flex") {
      return Array.from(pModal.querySelectorAll("button")).filter(function (el) { return el.offsetParent !== null; });
    }
    if (movieModal && !movieModal.hidden) {
      return Array.from(movieModal.querySelectorAll("button, a, .movie-card")).filter(function (el) {
        return !el.disabled && el.offsetParent !== null;
      });
    }
    var activeTabEl = activeBottomTab === "updates"
      ? document.getElementById("updatesTabSection")
      : (activeBottomTab === "search"
        ? document.getElementById("searchResultsSection")
        : (activeBottomTab === "myspace"
          ? document.getElementById("mySpaceSection")
          : document.getElementById("mainContentWrapper")));

    var list = [];
    if (activeTabEl) {
      activeTabEl.querySelectorAll(".banner-slide.active button, .menu-btn, .jj-pill-btn, #searchInput, #clearSearchBtn, .jj-myspace-join-btn, .movie-card").forEach(function (el) {
        if (!el.disabled && el.offsetParent !== null && list.indexOf(el) === -1) list.push(el);
      });
    }
    document.querySelectorAll(".jj-bottom-nav .jj-bnav-item").forEach(function (el) {
      if (el.offsetParent !== null && list.indexOf(el) === -1) list.push(el);
    });
    return list;
  }

  function focusInitialTvElement() {
    if (!isTvAppMode()) return;
    var items = getTvFocusableElements();
    if (!items.length) return;
    var preferred = items.find(function (el) { return el.classList.contains("btn-banner-primary"); }) ||
      items.find(function (el) { return el.classList.contains("movie-card"); }) ||
      items[0];
    if (preferred) {
      try { preferred.focus({ preventScroll: false }); } catch (e) {}
    }
  }

  function moveTvSpatialFocus(dir) {
    var items = getTvFocusableElements();
    if (!items.length) return;
    var active = document.activeElement;
    if (!active || items.indexOf(active) === -1) {
      focusInitialTvElement();
      return;
    }

    var cur = active.getBoundingClientRect();
    var cx = cur.left + cur.width / 2;
    var cy = cur.top + cur.height / 2;
    var best = null;
    var bestScore = Infinity;

    items.forEach(function (el) {
      if (el === active) return;
      var r = el.getBoundingClientRect();
      var tx = r.left + r.width / 2;
      var ty = r.top + r.height / 2;
      var dx = tx - cx;
      var dy = ty - cy;
      var ok = false;
      var score = Infinity;

      if (dir === "ArrowRight" && dx > 10) {
        ok = true;
        score = dx + Math.abs(dy) * 2.6;
      } else if (dir === "ArrowLeft" && dx < -10) {
        ok = true;
        score = Math.abs(dx) + Math.abs(dy) * 2.6;
      } else if (dir === "ArrowDown" && dy > 10) {
        ok = true;
        score = dy + Math.abs(dx) * 1.4;
      } else if (dir === "ArrowUp" && dy < -10) {
        ok = true;
        score = Math.abs(dy) + Math.abs(dx) * 1.4;
      }

      if (ok && score < bestScore) {
        bestScore = score;
        best = el;
      }
    });

    if (best) {
      try {
        best.focus({ preventScroll: false });
        best.scrollIntoView({ behavior: "smooth", block: "nearest", inline: "nearest" });
      } catch (e) {}
    }
  }

  window.handleTvBack = function () {
    var pModal = document.getElementById("inAppVideoModal");
    if (pModal && pModal.style.display === "flex") {
      closeInAppPlayer();
      return "handled";
    }
    if (movieModal && !movieModal.hidden) {
      closeMovieModal(false);
      return "handled";
    }
    if (activeBottomTab !== "home") {
      switchBottomTab("home");
      return "handled";
    }
    return "exit";
  };

  if (isTvAppMode()) {
    document.addEventListener("keydown", function (e) {
      var k = e.key;
      if (k === "ArrowUp" || k === "ArrowDown" || k === "ArrowLeft" || k === "ArrowRight") {
        if (document.activeElement && document.activeElement.tagName === "INPUT" && (k === "ArrowLeft" || k === "ArrowRight")) {
          return;
        }
        e.preventDefault();
        moveTvSpatialFocus(k);
      } else if (k === "Enter") {
        var act = document.activeElement;
        if (act && act.tagName !== "INPUT") {
          e.preventDefault();
          act.click();
        }
      }
    });
  }

  // ---------- Hide APK Download Buttons Inside Android App ----------
  if (isRunningInsideApk()) {
    var st = document.createElement("style");
    st.textContent = '.jj-apk-btn, .nav-download-app, .footer-app-link, a[href*="jj-movies.apk"]:not(.jj-strict-update-btn), a[href*="jj-movies-tv.apk"]:not(.jj-strict-update-btn) { display: none !important; }';
    document.head.appendChild(st);
  }

  // ---------- Events & Back Handling ----------
  if (searchInput) searchInput.addEventListener("input", handleLiveSearch);
  if (genreFilter) genreFilter.addEventListener("change", renderMovies);
  var closeModalBtn = document.getElementById("closeModal");
  if (closeModalBtn) closeModalBtn.addEventListener("click", function () { closeMovieModal(false); });

  document.addEventListener("keydown", function (event) {
    if (event.key === "Escape") {
      if (window.__JJ_APP_BLOCKED) return;
      var dlSheet = document.getElementById("jjDownloadSheetBackdrop");
      if (dlSheet && !dlSheet.hidden) { closeDownloadSheet(); return; }
      var noticeModal = document.getElementById("jjStartupNoticeModal");
      if (noticeModal) { noticeModal.remove(); return; }
      closeInAppPlayer();
      closeMovieModal(false);
    }
  });

  window.addEventListener("popstate", function () {
    var dlSheet = document.getElementById("jjDownloadSheetBackdrop");
    if (dlSheet && !dlSheet.hidden) { closeDownloadSheet(); return; }
    var noticeModal = document.getElementById("jjStartupNoticeModal");
    if (noticeModal) { noticeModal.remove(); return; }
    var vModal = document.getElementById("inAppVideoModal");
    if (vModal && vModal.style.display === "flex") {
      if (isInFullscreen()) {
        exitTrueFullscreen();
        try { history.pushState({ jjPlayerOpen: true }, "", window.location.href); } catch (e) {}
        return;
      }
      closeInAppPlayer(true);
      return;
    }
    if (movieModal && !movieModal.hidden) {
      closeMovieModal(true);
    }
  });

  // ---------- Offline Signal Screen + Retry Button ----------
  function showOfflineScreen(isFullBlock) {
    var bar = document.getElementById("jjOfflineBar");
    if (!bar) {
      bar = document.createElement("div");
      bar.id = "jjOfflineBar";
      bar.style.cssText =
        "position:fixed;top:60px;left:50%;transform:translateX(-50%);z-index:99999;" +
        "background:#ff2450;color:#fff;font-size:13px;font-weight:800;padding:8px 18px;" +
        "border-radius:999px;box-shadow:0 8px 24px rgba(0,0,0,0.75);white-space:nowrap;";
      bar.textContent = "📡 Offline Mode — No Internet Connection";
      document.body.appendChild(bar);
    }
    bar.style.display = "block";

    if (!isFullBlock) return;

    var screen = document.getElementById("jjTvOfflineScreen");
    if (!screen) {
      screen = document.createElement("div");
      screen.id = "jjTvOfflineScreen";
      screen.style.cssText =
        "position:fixed;inset:0;z-index:100005;background:#0b0d14;color:#fff;" +
        "display:flex;flex-direction:column;align-items:center;justify-content:center;" +
        "text-align:center;padding:32px;";
      screen.innerHTML =
        '<div style="font-size:58px;margin-bottom:14px;">📡</div>' +
        '<h2 style="margin:0 0 8px;font-size:24px;font-weight:900;">No Internet Connection</h2>' +
        '<p style="margin:0 0 22px;color:#94a3b8;font-size:14px;max-width:380px;">' +
          'Wi-Fi / Internet check chesi Retry nokkandi. Movie details & streaming kosam internet avasaram.' +
        '</p>' +
        '<button type="button" id="jjTvOfflineRetryBtn" style="background:linear-gradient(135deg,#ff2450,#ff6b00);color:#fff;border:none;border-radius:12px;padding:13px 32px;font-size:15px;font-weight:800;cursor:pointer;">↻ Retry Connection</button>';
      document.body.appendChild(screen);

      var retryBtn = document.getElementById("jjTvOfflineRetryBtn");
      if (retryBtn) {
        retryBtn.addEventListener("click", function () {
          showToast("⚡ Checking connection...");
          loadMovies();
          initSettings();
        });
      }
    }
    screen.style.display = "flex";
    var btn = document.getElementById("jjTvOfflineRetryBtn");
    if (btn) setTimeout(function () { btn.focus(); }, 80);
  }

  function showOfflineBar() {
    showOfflineScreen(movies.length === 0);
  }

  function hideOfflineBar() {
    var bar = document.getElementById("jjOfflineBar");
    if (bar) bar.style.display = "none";
    var screen = document.getElementById("jjTvOfflineScreen");
    if (screen) screen.style.display = "none";
  }

  window.addEventListener("offline", showOfflineBar);
  window.addEventListener("online", function () {
    hideOfflineBar();
    loadMovies();
    initSettings();
  });

  // ---------- Pull-to-Refresh (Mobile Only) ----------
  (function initPullToRefresh() {
    if (isTvAppMode()) return;

    var THRESHOLD = 95;
    var MAX_PULL = 140;
    var startY = 0;
    var startX = 0;
    var pullDist = 0;
    var isPulling = false;
    var isRefreshing = false;

    var indicator = document.createElement("div");
    indicator.id = "jjPtrIndicator";
    indicator.style.cssText =
      "position:fixed;top:0;left:50%;transform:translate(-50%,-110%);z-index:99998;" +
      "background:rgba(18,21,31,0.96);border:1px solid rgba(255,36,80,0.65);color:#fff;" +
      "font-size:12px;font-weight:800;padding:8px 16px;border-radius:999px;" +
      "box-shadow:0 8px 24px rgba(0,0,0,0.65);transition:transform 0.2s ease,opacity 0.2s ease;" +
      "pointer-events:none;white-space:nowrap;opacity:0;";
    indicator.textContent = "↓ Pull to refresh";
    document.body.appendChild(indicator);

    function isOverlayOpen() {
      var vModal = document.getElementById("inAppVideoModal");
      var nModal = document.getElementById("jjStartupNoticeModal");
      return Boolean(
        window.__JJ_APP_BLOCKED ||
        (movieModal && !movieModal.hidden) ||
        (vModal && vModal.style.display === "flex") ||
        nModal
      );
    }

    document.addEventListener("touchstart", function (e) {
      if (isRefreshing || isOverlayOpen()) return;
      if (window.scrollY > 2 || !e.touches || e.touches.length !== 1) return;
      startY = e.touches[0].clientY;
      startX = e.touches[0].clientX;
      pullDist = 0;
      isPulling = true;
      indicator.style.transition = "none";
    }, { passive: true });

    document.addEventListener("touchmove", function (e) {
      if (!isPulling || isRefreshing) return;
      if (window.scrollY > 2) {
        isPulling = false;
        indicator.style.opacity = "0";
        return;
      }
      var dy = e.touches[0].clientY - startY;
      var dx = Math.abs(e.touches[0].clientX - startX);
      if (dy <= 0 || dx > dy) {
        pullDist = 0;
        indicator.style.opacity = "0";
        return;
      }
      pullDist = Math.min(MAX_PULL, dy * 0.55);
      if (pullDist > 15) {
        indicator.style.opacity = "1";
        indicator.style.transform = "translate(-50%, " + Math.round(pullDist - 25) + "px)";
        indicator.textContent = pullDist >= THRESHOLD ? "↻ Release to refresh" : "↓ Pull to refresh";
      }
    }, { passive: true });

    document.addEventListener("touchend", function () {
      if (!isPulling) return;
      isPulling = false;
      indicator.style.transition = "transform 0.2s ease, opacity 0.2s ease";
      if (pullDist >= THRESHOLD && !isRefreshing) {
        isRefreshing = true;
        indicator.textContent = "⚡ Refreshing...";
        indicator.style.transform = "translate(-50%, 68px)";
        indicator.style.opacity = "1";
        Promise.resolve()
          .then(function () { loadMovies(); initSettings(); })
          .finally(function () {
            setTimeout(function () {
              isRefreshing = false;
              indicator.style.transform = "translate(-50%, -110%)";
              indicator.style.opacity = "0";
            }, 900);
          });
      } else {
        indicator.style.transform = "translate(-50%, -110%)";
        indicator.style.opacity = "0";
      }
      pullDist = 0;
    }, { passive: true });
  })();

  loadMovies();
  initSettings();

  if ("serviceWorker" in navigator && (location.protocol === "https:" || location.hostname === "localhost")) {
    window.addEventListener("load", function () {
      navigator.serviceWorker.register("./sw.js").catch(function () {});
    });
  }
})();
