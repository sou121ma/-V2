/**
 * মেসের হিসাব V2 (Messer Hisab) — Live API Data Loader
 *
 * Fetches the latest MesserHisab JSON payload directly from the configured
 * API_DATA_ENDPOINT instead of reading a static MesserHisab_Backup.json file.
 */

(function (globalScope) {
  "use strict";

  const API_DATA_ENDPOINT = "https://sou121ma.thsite.top/messV2/api/get-data.php";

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
   * Supports both direct MesserHisab root JSON objects (matching API_DATA_ENDPOINT.txt)
   * and `{ success: true, data: { ... } }` envelope responses.
   */
  async function fetchDataFromApiEndpoint(endpointUrl = API_DATA_ENDPOINT, versionHint = "live") {
    const targetUrl = String(endpointUrl || API_DATA_ENDPOINT).trim();
    if (!isValidApiEndpointUrl(targetUrl)) {
      const err = new Error("Invalid API_DATA_ENDPOINT URL.");
      err.code = "INVALID_ENDPOINT";
      throw err;
    }

    if (typeof navigator !== "undefined" && navigator.onLine === false) {
      const err = new Error("No internet connection.");
      err.code = "NETWORK_ERROR";
      throw err;
    }

    const requestUrl = buildFreshEndpointUrl(targetUrl, versionHint);
    let response;
    try {
      // Use CORS-safelisted headers only so cross-origin GET requests never fail preflight
      response = await fetch(requestUrl, {
        method: "GET",
        cache: "no-store",
        headers: {
          Accept: "application/json",
        },
      });
    } catch (networkErr) {
      const err = new Error(networkErr?.message || "Failed to connect to API endpoint.");
      err.code = "NETWORK_ERROR";
      throw err;
    }

    const contentType = response.headers.get("Content-Type") || "";
    let rawText;
    try {
      rawText = await response.text();
    } catch (_readErr) {
      const err = new Error("Could not read API response body.");
      err.code = "NETWORK_ERROR";
      throw err;
    }

    const cleanText = rawText.replace(/^\uFEFF/, "");
    if (!cleanText.trim()) {
      const err = new Error("Empty response received from API endpoint.");
      err.code = "EMPTY_RESPONSE";
      throw err;
    }

    if (looksLikeHtmlOrPhpResponse(cleanText, contentType)) {
      const err = new Error("API endpoint returned HTML instead of JSON.");
      err.code = "NON_JSON_RESPONSE";
      throw err;
    }

    let parsed;
    try {
      parsed = JSON.parse(cleanText);
    } catch (_parseErr) {
      const err = new Error(`Invalid JSON syntax from API (HTTP ${response.status}).`);
      err.code = "INVALID_JSON";
      throw err;
    }

    if (!response.ok || (parsed && typeof parsed === "object" && parsed.success === false)) {
      const err = new Error(
        (parsed && typeof parsed === "object" && parsed.message) ||
          `API request failed (HTTP ${response.status}).`
      );
      err.code = (parsed && typeof parsed === "object" && parsed.code) || "API_ERROR";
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

  globalScope.API_DATA_ENDPOINT = API_DATA_ENDPOINT;
  globalScope.MesserHisabApi = Object.freeze({
    API_DATA_ENDPOINT,
    isValidApiEndpointUrl,
    fetchDataFromApiEndpoint,
  });
})(window);
