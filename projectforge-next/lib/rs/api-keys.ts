/**
 * The api keys (`/api/v1` for scripts and other machine clients): the logged-in user's own ones
 * (`MyApiKeysRest`, `/rs/myAccount/apiKeys`) and, for admins, those of all users (`ApiKeyAdminRest`,
 * `/rs/apiKeys`). A key itself is only ever answered once, by `createMyApiKey`.
 *
 * Creating a key requires a fresh second factor: the backend answers 403 `twoFactorRequired`, which
 * `rawRequest` handles by asking for it and repeating the call.
 */

import { rawRequest, request, RsError } from "./client";

export const MY_API_KEYS_QUERY_KEY = ["myApiKeys"] as const;
export const ALL_API_KEYS_QUERY_KEY = ["apiKeys"] as const;

/** An api key as listed (`ApiKeyDTO`): never the key, only its first characters. */
export interface ApiKey {
  id: number;
  name: string;
  keyPrefix: string;
  scopes: string[];
  scopeLabels: string[];
  /** `yyyy-MM-dd`. */
  validUntil: string;
  validUntilFormatted: string;
  expired: boolean;
  allowedIps?: string | null;
  createdFormatted?: string | null;
  lastUsedFormatted?: string | null;
  lastUsedIp?: string | null;
  /** Admin list only. */
  userId?: number | null;
  userDisplayName?: string | null;
}

export interface ApiKeyScope {
  value: string;
  label: string;
  description: string;
}

export interface MyApiKeys {
  keys: ApiKey[];
  /** The scopes the user may give a key. */
  scopes: ApiKeyScope[];
  /** `yyyy-MM-dd`: the latest valid-until allowed. */
  maxValidUntil: string;
  maxValidityDays: number;
  /** False for a restricted or demo user (a shared account). */
  writeAccess: boolean;
}

export interface ApiKeyCreateData {
  name: string;
  validUntil: string | null;
  scopes: string[];
  allowedIps: string;
}

export interface ApiKeyFieldError {
  message?: string | null;
  fieldId?: string | null;
}

export type ApiKeyCreateResult =
  | { kind: "created"; key: string; apiKey: ApiKey; keys: ApiKey[] }
  | { kind: "validationErrors"; errors: ApiKeyFieldError[] };

export function fetchMyApiKeys(signal?: AbortSignal): Promise<MyApiKeys> {
  return request<MyApiKeys>("/rs/myAccount/apiKeys", { method: "GET" }, signal);
}

/** Creates a key of the logged-in user. HTTP 406 carries the `validationErrors`. */
export async function createMyApiKey(
  data: ApiKeyCreateData
): Promise<ApiKeyCreateResult> {
  const path = "/rs/myAccount/apiKeys/create";
  const res = await rawRequest(path, {
    method: "POST",
    body: JSON.stringify(data),
  });
  if (res.status === 406) {
    const body = (await res.json().catch(() => null)) as {
      validationErrors?: ApiKeyFieldError[];
    } | null;
    return { kind: "validationErrors", errors: body?.validationErrors ?? [] };
  }
  if (!res.ok) {
    throw new RsError(res.status, `${res.status} ${res.statusText}: ${path}`);
  }
  const body = (await res.json()) as {
    key: string;
    apiKey: ApiKey;
    keys: ApiKey[];
  };
  return { kind: "created", ...body };
}

/** Revokes a key of the logged-in user. Answers the remaining keys. */
export function revokeMyApiKey(id: number): Promise<ApiKey[]> {
  return request<ApiKey[]>(
    `/rs/myAccount/apiKeys/revoke?id=${encodeURIComponent(id)}`,
    { method: "POST" }
  );
}

/** The keys of all users (admins only). */
export function fetchAllApiKeys(signal?: AbortSignal): Promise<ApiKey[]> {
  return request<ApiKey[]>("/rs/apiKeys", { method: "GET" }, signal);
}

/** Revokes a key of any user (admins only). Answers the remaining keys of all users. */
export function revokeApiKey(id: number): Promise<ApiKey[]> {
  return request<ApiKey[]>(`/rs/apiKeys/revoke?id=${encodeURIComponent(id)}`, {
    method: "POST",
  });
}
