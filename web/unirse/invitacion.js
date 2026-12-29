"use strict";

// The same rules as the apps; they are written down in docs/vectores/README.md.
(function () {
  const WEB = "https://cortins-05.github.io/carlostravels/unirse/#";
  const APP = "carlostravels://unirse?";

  function decode(text) {
    const bytes = [];
    for (let i = 0; i < text.length; i++) {
      if (text[i] !== "%") {
        bytes.push(text.charCodeAt(i));
        continue;
      }
      const hex = text.slice(i + 1, i + 3);
      if (!/^[0-9A-Fa-f]{2}$/.test(hex)) return null;
      bytes.push(parseInt(hex, 16));
      i += 2;
    }
    try {
      return new TextDecoder("utf-8", { fatal: true, ignoreBOM: true }).decode(new Uint8Array(bytes));
    } catch {
      return null;
    }
  }

  function validName(name) {
    const length = Array.from(name).length;
    return length >= 1 && length <= 40 && !/^\p{Zs}+$/u.test(name)
      && !/[\p{Cc}\p{Bidi_Control}\u2028\u2029]/u.test(name);
  }

  function parse(link) {
    const text = link.replace(/^[ \t\r\n]+|[ \t\r\n]+$/g, "");
    const prefix = [WEB, APP].find((start) => text.startsWith(start));
    if (text.length > 2048 || !/^[!-~]*$/.test(text) || !prefix) return { error: "not_invitation" };
    const query = text.slice(prefix.length);
    if (query.includes("#")) return { error: "not_invitation" };

    const pairs = [];
    for (const part of query.split("&")) {
      if (part === "") continue;
      const at = part.indexOf("=");
      const key = decode(at < 0 ? part : part.slice(0, at));
      const value = decode(at < 0 ? "" : part.slice(at + 1));
      if (key === null || value === null) return { error: "encoding" };
      pairs.push([key, value]);
    }
    const values = new Map();
    for (const [key, value] of pairs) {
      if (values.has(key)) return { error: "duplicate" };
      values.set(key, value);
    }

    if (values.get("v") !== "1") return { error: "version" };
    const id = values.get("f");
    if (id === undefined || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id)) {
      return { error: "family_id" };
    }
    const name = values.get("n");
    if (name === undefined || !validName(name)) return { error: "name" };
    return { familyId: id.toLowerCase(), familyName: name };
  }

  function appLink(family) {
    const name = encodeURIComponent(family.familyName)
      .replace(/[!'()*]/g, (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase());
    return APP + "v=1&f=" + family.familyId + "&n=" + name;
  }

  function show() {
    const invitation = document.getElementById("invitacion");
    const error = document.getElementById("error");
    const button = document.getElementById("abrir");
    // Always read from the fragment, which the browser does not send to the server.
    const result = parse(WEB + window.location.hash.slice(1));

    invitation.hidden = Boolean(result.error);
    error.hidden = !result.error;
    document.getElementById("familia").textContent = result.error ? "" : result.familyName;
    if (result.error) {
      button.removeAttribute("href");
      error.textContent = result.error === "version"
        ? "Esta invitación es de otra versión. Actualiza la app y pide que te la envíen otra vez."
        : "Esta invitación no es válida o está incompleta. Pide que te la envíen otra vez.";
    } else {
      button.setAttribute("href", appLink(result));
      error.textContent = "";
    }
  }

  if (typeof document === "undefined") {
    // Only for checking the rules against the shared vectors outside a browser.
    module.exports = { parse, appLink };
    return;
  }
  window.addEventListener("hashchange", show);
  show();
})();
