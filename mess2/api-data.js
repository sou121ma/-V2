/**
 * মেসের হিসাব V2 (Messer Hisab) — Reusable API Endpoint Data Loader
 *
 * Fetches live MesserHisab JSON data from the configured API_DATA_ENDPOINT
 * (default: https://sou121ma.thsite.top/messV2/api/get-data.php) with
 * cache-busting, strict URL validation, and safe JSON parsing.
 */

(function (globalScope) {
  "use strict";

  const DEFAULT_API_DATA_ENDPOINT = "https://sou121ma.thsite.top/messV2/api/get-data.php";

  function isValidApiEndpointUrl(rawUrl) {
    if (typeof rawUrl !== "string") return false;
    const trimmed = rawUrl.trim();
    if (!trimmed || trimmed.length > 2048 || /[\s\x00-\x1F\x7F]/.test(trimmed)) {
      return false;
    }
    try {
      const parsed = new URL(trimmed);
      if (parsed.protocol !== "https:" && parsed.protocol !== "http:") {
        return false;
      }
      if (!parsed.hostname || parsed.username || parsed.password) {
        return false;
      }
      return true;
    } catch (_err) {
      return false;
    }
  }

  function looksLikeHtmlOrPhpResponse(rawText, contentType) {
    const ct = String(contentType || "").toLowerCase();
    if (ct.includes("text/html") || ct.includes("application/xhtml")) {
      return true;
    }
    const start = String(rawText || "").replace(/^\uFEFF/, "").trimStart().toLowerCase();
    return (
      start.startsWith("<!doctype") ||
      start.startsWith("<html") ||
      start.startsWith("<head") ||
      start.startsWith("<body") ||
      start.startsWith("<script") ||
      start.startsWith("<?php")
    );
  }

  function buildFreshEndpointUrl(endpointUrl, versionHint) {
    const cleanVer = String(versionHint || "live").replace(/[^a-zA-Z0-9_-]/g, "");
    const rand = Math.random().toString(36).slice(2, 8);
    const sep = endpointUrl.includes("?") ? "&" : "?";
    return `${endpointUrl}${sep}_ts=${encodeURIComponent(`${cleanVer}_${Date.now()}_${rand}`)}`;
  }

  /**
   * Fetches and parses live MesserHisab JSON data from the given API endpoint.
   * Supports both direct root JSON objects (matching API_DATA_ENDPOINT.txt)
   * and `{ success: true, data: { ... } }` envelope objects.
   */
  async function fetchFromEndpoint(endpointUrl, versionHint = "live") {
    const targetUrl = String(endpointUrl || DEFAULT_API_DATA_ENDPOINT).trim();
    if (!isValidApiEndpointUrl(targetUrl)) {
      const err = new Error("API_DATA_ENDPOINT URL সঠিক নয়। Admin Panel থেকে বৈধ https:// URL সেট করুন।");
      err.code = "INVALID_ENDPOINT";
      throw err;
    }

    if (typeof navigator !== "undefined" && navigator.onLine === false) {
      const err = new Error("আপনার ইন্টারনেট সংযোগ বিচ্ছিন্ন রয়েছে।");
      err.code = "NETWORK_ERROR";
      throw err;
    }

    const requestUrl = buildFreshEndpointUrl(targetUrl, versionHint);
    let response;
    try {
      // Keep headers CORS-safelisted so cross-origin GET requests work without OPTIONS preflight
      response = await fetch(requestUrl, {
        method: "GET",
        cache: "no-store",
        headers: {
          Accept: "application/json",
        },
      });
    } catch (_networkErr) {
      const err = new Error("API Endpoint-এর সাথে সংযোগ করা যায়নি। URL ও ইন্টারনেট সংযোগ যাচাই করুন।");
      err.code = "NETWORK_ERROR";
      throw err;
    }

    const contentType = response.headers.get("Content-Type") || "";
    let rawText;
    try {
      rawText = await response.text();
    } catch (_readErr) {
      const err = new Error("API সার্ভার থেকে ডেটা পড়া যায়নি।");
      err.code = "NETWORK_ERROR";
      throw err;
    }

    const cleanText = rawText.replace(/^\uFEFF/, "");
    if (!cleanText.trim()) {
      const err = new Error("API Endpoint থেকে খালি রেসপন্স পাওয়া গেছে।");
      err.code = "EMPTY_FILE";
      throw err;
    }

    if (looksLikeHtmlOrPhpResponse(cleanText, contentType)) {
      const err = new Error("API Endpoint JSON-এর পরিবর্তে HTML রেসপন্স পাঠিয়েছে। অনুগ্রহ করে Endpoint URL যাচাই করুন বা পেজটি রিলোড করুন।");
      err.code = "NON_JSON_RESPONSE";
      throw err;
    }

    let parsed;
    try {
      parsed = JSON.parse(cleanText);
    } catch (_parseErr) {
      const err = new Error(`API Endpoint থেকে বৈধ JSON পাওয়া যায়নি (HTTP ${response.status})।`);
      err.code = "INVALID_JSON_SYNTAX";
      throw err;
    }

    if (!response.ok || (parsed && typeof parsed === "object" && parsed.success === false)) {
      const err = new Error(
        (parsed && typeof parsed === "object" && parsed.message) ||
          `API সার্ভার থেকে ত্রুটি পাওয়া গেছে (HTTP ${response.status})।`
      );
      err.code = (parsed && typeof parsed === "object" && parsed.code) || "SERVER_ERROR";
      err.httpStatus = response.status;
      throw err;
    }

    const payload =
      parsed &&
      typeof parsed === "object" &&
      !Array.isArray(parsed) &&
      parsed.data &&
      typeof parsed.data === "object" &&
      !Array.isArray(parsed.data)
        ? parsed.data
        : parsed;

    return {
      payload,
      endpointUrl: targetUrl,
      fetchedAt: Date.now(),
    };
  }

  globalScope.API_DATA_ENDPOINT = DEFAULT_API_DATA_ENDPOINT;
  globalScope.MesserHisabApi = Object.freeze({
    DEFAULT_API_DATA_ENDPOINT,
    isValidApiEndpointUrl,
    fetchFromEndpoint,
  });
})(window);
