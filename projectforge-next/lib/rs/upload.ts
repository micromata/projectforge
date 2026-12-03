/**
 * The one request in this app that does not go through `rawRequest`: a file upload that reports its
 * progress.
 *
 * `fetch` cannot do that. It has no upload-progress event at all, and the streaming request bodies
 * that would allow counting bytes yourself require HTTP/2 and are unsupported in Safari and Firefox.
 * `XMLHttpRequest.upload.onprogress` is the only portable way — which is why the legacy frontend
 * used XHR here too (`SingleFileUploadWithProgress.tsx`).
 *
 * What is lost by leaving `rawRequest`: the transparent 2FA and CSRF-token retries — a retry would
 * mean sending the whole file a second time. The token expires after an hour (SessionCsrfService),
 * so a fresh one is fetched before every upload instead; a stale one after that means the session is
 * gone, and the reload after re-login repeats the upload anyway. Everything else (cookie, CSRF
 * header, `X-PF-Frontend`) is mirrored below.
 */

import { fetchUserStatus, frontendOutdatedError, getCsrfToken } from "./client";
import {
  checkServedFrontendBuild,
  FRONTEND_BUILD_HEADER,
  type FrontendOutdatedBody,
  frontendBuildHeaders,
} from "./frontend-build";

export interface UploadProgress {
  /** Bytes sent so far. */
  loaded: number;
  /** Total bytes, or null while the browser cannot tell (`lengthComputable` false). */
  total: number | null;
  /** 0-100, rounded; null while the total is unknown. */
  percent: number | null;
  /** Smoothed upload speed in bytes per second, or null until two progress events allow a measurement. */
  bytesPerSecond: number | null;
}

/** Progress events closer together than this are folded into the next one — their rate would be noise. */
const MIN_SAMPLE_MILLIS = 250;
/** Weight of the newest sample in the smoothed speed. */
const SMOOTHING = 0.3;

export interface UploadOptions {
  onProgress?: (progress: UploadProgress) => void;
  /** Aborts the transfer — for the cancel button of a running upload. */
  signal?: AbortSignal;
  /**
   * The type of a plain body (a `Blob` sent as it is, e.g. `application/zip`); a FormData body sets its
   * own, boundary included.
   */
  contentType?: string;
}

export interface UploadResponse {
  status: number;
  /** Raw body; the caller parses it, since only it knows the protocol. */
  text: string;
}

/** Thrown when the transfer itself failed (network, abort) — as opposed to an HTTP error status. */
export class UploadError extends Error {
  constructor(
    message: string,
    /** True if the caller aborted it, so a UI can stay quiet about it. */
    public readonly aborted = false
  ) {
    super(message);
    this.name = "UploadError";
  }
}

/**
 * POSTs a multipart body (or a plain file, see [UploadOptions.contentType]) and reports progress while
 * it goes out.
 *
 * Resolves for **every** HTTP status, error statuses included: the attachment protocol answers a
 * refusal with 200 and a TOAST, so the status is data for the caller rather than a reason to throw.
 * Only a failed transfer rejects, and the refusal of an outdated frontend (an RsError with `frontendOutdated`).
 */
export async function uploadWithProgress(
  path: string,
  body: FormData | Blob,
  options: UploadOptions = {}
): Promise<UploadResponse> {
  // Stores the token itself (see the file comment). A failure is left to the upload, which then
  // answers with the status the caller knows how to report.
  await fetchUserStatus(options.signal).catch(() => undefined);
  const res = await send(path, body, options);
  // Refused because this frontend is outdated: the same error as any other refused write (rawRequest), not a status
  // each caller would report as a raw "409".
  if (res.status === 409 && isFrontendOutdated(res.text)) {
    throw frontendOutdatedError(path);
  }
  return res;
}

function isFrontendOutdated(text: string): boolean {
  try {
    return (
      (JSON.parse(text) as FrontendOutdatedBody)?.frontendOutdated === true
    );
  } catch {
    return false;
  }
}

function send(
  path: string,
  body: FormData | Blob,
  { onProgress, signal, contentType }: UploadOptions
): Promise<UploadResponse> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new UploadError("aborted", true));
      return;
    }
    const xhr = new XMLHttpRequest();
    xhr.open("POST", path);
    // Same as fetch's `credentials: "include"` — the session lives in the JSESSIONID cookie.
    xhr.withCredentials = true;
    // No Content-Type for FormData: the browser derives it, boundary included.
    if (contentType && !(body instanceof FormData))
      xhr.setRequestHeader("Content-Type", contentType);
    xhr.setRequestHeader("X-PF-Frontend", "next");
    for (const [name, value] of Object.entries(frontendBuildHeaders()))
      xhr.setRequestHeader(name, value);
    const token = getCsrfToken();
    if (token) xhr.setRequestHeader("X-PF-CSRF-Token", token);

    const onAbort = () => xhr.abort();
    signal?.addEventListener("abort", onAbort);
    const done = () => signal?.removeEventListener("abort", onAbort);

    if (onProgress) {
      let sample = { time: performance.now(), loaded: 0 };
      let speed: number | null = null;
      xhr.upload.onprogress = (event) => {
        const now = performance.now();
        if (now - sample.time >= MIN_SAMPLE_MILLIS) {
          const current =
            ((event.loaded - sample.loaded) / (now - sample.time)) * 1000;
          speed =
            speed == null
              ? current
              : SMOOTHING * current + (1 - SMOOTHING) * speed;
          sample = { time: now, loaded: event.loaded };
        }
        const total = event.lengthComputable ? event.total : null;
        onProgress({
          loaded: event.loaded,
          total,
          percent: total ? Math.round((event.loaded / total) * 100) : null,
          bytesPerSecond: speed,
        });
      };
    }
    xhr.onload = () => {
      done();
      // Same as rawRequest: an outdated frontend asks for a reload (the 409 itself reaches the caller as a status).
      checkServedFrontendBuild(xhr.getResponseHeader(FRONTEND_BUILD_HEADER));
      resolve({ status: xhr.status, text: xhr.responseText });
    };
    xhr.onerror = () => {
      done();
      // XHR deliberately withholds the cause of a network error (it would leak cross-origin
      // information), so there is nothing more specific to report here.
      reject(new UploadError("network error"));
    };
    xhr.onabort = () => {
      done();
      reject(new UploadError("aborted", true));
    };
    xhr.ontimeout = () => {
      done();
      reject(new UploadError("timeout"));
    };

    xhr.send(body);
  });
}
