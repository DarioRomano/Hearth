/**
 * Where the app lives: "" normally, "/hearth" behind the NAS's own web
 * server (the Synology package registers that alias, which also makes Hearth
 * reachable through QuickConnect).
 */
export const BASE = /^\/hearth(\/|$)/.test(window.location.pathname) ? '/hearth' : '';

/** The server's address as people should type it into the app, e.g. https://nas:5001/hearth. */
export const SERVER_URL = window.location.origin + BASE;
