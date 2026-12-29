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

  // Only https with a domain name and an optional port, already in its shortest form.
  function validServer(address) {
    const label = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?";
    const found = new RegExp("^https://((?:" + label + "\\.)+(" + label + "))(?::([1-9][0-9]{0,4}))?$").exec(address);
    if (!found || address.length > 300 || found[1].length > 253 || !/[a-z]/.test(found[2])) return false;
    return found[3] === undefined || (Number(found[3]) <= 65535 && found[3] !== "443");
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

    const version = values.get("v");
    if (version !== "1" && version !== "2") return { error: "version" };
    const id = values.get("f");
    if (id === undefined || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id)) {
      return { error: "family_id" };
    }
    const name = values.get("n");
    if (name === undefined || !validName(name)) return { error: "name" };
    const family = { familyId: id.toLowerCase(), familyName: name };
    // A group of friends says so; anything else is a family.
    if (values.get("k") === "friends") family.kind = "friends";
    if (version === "1") {
      if (values.get("t") === "drive") {
        family.drive = true;
        // The iOS client of the family's Google project; a malformed one is ignored.
        const client = values.get("i");
        if (client !== undefined && client.length <= 128
          && /^[0-9]{1,30}-[a-z0-9]{1,64}\.apps\.googleusercontent\.com$/.test(client)) {
          family.iosClientId = client;
        }
      }
      return family;
    }
    const server = values.get("s");
    if (server === undefined || !validServer(server)) return { error: "server" };
    const code = values.get("c");
    if (code === undefined || !/^[A-Z2-7]{32}$/.test(code)) return { error: "code" };
    return Object.assign(family, { server, code });
  }

  function encode(text) {
    return encodeURIComponent(text)
      .replace(/[!'()*]/g, (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase());
  }

  // Built again from the accepted values, never copied from what arrived.
  function appLink(family) {
    const common = "f=" + family.familyId + "&n=" + encode(family.familyName);
    const last = family.kind === "friends" ? "&k=friends" : "";
    if (family.server) return APP + "v=2&" + common + "&s=" + encode(family.server) + "&c=" + family.code + last;
    return APP + "v=1&" + common + (family.drive ? "&t=drive" : "")
      + (family.iosClientId ? "&i=" + family.iosClientId : "") + last;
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
    const friends = result.kind === "friends";
    for (const element of document.querySelectorAll("[data-friends]")) {
      // The page is written for a family; the other words are next to each text.
      element.dataset.family = element.dataset.family || element.textContent;
      element.textContent = friends ? element.dataset.friends : element.dataset.family;
    }
    document.getElementById("servidor").textContent = result.server ? result.server.slice("https://".length) : "";
    document.getElementById("con-servidor").hidden = !result.server;
    document.getElementById("con-drive").hidden = !result.drive;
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
