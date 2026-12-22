import { applicationDefault, cert, getApps, initializeApp, type App } from "firebase-admin/app";
import { getAuth, type Auth } from "firebase-admin/auth";
import type { ServerConfig } from "../config/Environment";
import type { Logger } from "../utils/Logger";

export interface AuthenticatedIdentity {
  uid: string;
  displayName: string;
  issuedAtSec: number;
  expiresAtSec: number;
  tokenProvider: string;
}

export type AuthFailureReason =
  | "TOKEN_MISSING"
  | "TOKEN_MALFORMED"
  | "TOKEN_EXPIRED"
  | "TOKEN_REVOKED"
  | "TOKEN_INVALID"
  | "AUTH_UNAVAILABLE";

export type AuthVerificationResult =
  | { ok: true; identity: AuthenticatedIdentity }
  | { ok: false; code: AuthFailureReason; message: string };

export interface TokenVerifier {
  readonly isConfigured: boolean;
  verifyIdToken(idToken: string): Promise<AuthVerificationResult>;
}

const MIN_JWT_LENGTH = 32;
const MAX_JWT_LENGTH = 4096;
const JWT_SHAPE = /^[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+$/;

function sanitizeDisplayName(name: unknown, uid: string): string {
  if (typeof name === "string") {
    const cleaned = name
      .replace(/[\u0000-\u001F\u007F<>]/g, "")
      .trim()
      .slice(0, 24);
    if (cleaned.length >= 2) return cleaned;
  }
  return `Pilot-${uid.slice(0, 6).toUpperCase()}`;
}

export class FirebaseAuthVerifier implements TokenVerifier {
  private auth: Auth | null = null;
  private initError: string | null = null;

  constructor(private readonly config: ServerConfig, private readonly logger: Logger) {
    this.initialize();
  }

  get isConfigured(): boolean {
    return this.auth !== null;
  }

  private initialize(): void {
    try {
      const existing = getApps();
      let app: App;

      if (existing.length > 0) {
        app = existing[0];
      } else if (this.config.firebaseServiceAccountJson) {
        const parsed = JSON.parse(this.config.firebaseServiceAccountJson) as Record<string, unknown>;
        if (!parsed.project_id || !parsed.client_email || !parsed.private_key) {
          throw new Error("FIREBASE_SERVICE_ACCOUNT_JSON is missing required service account fields");
        }
        app = initializeApp({
          credential: cert(parsed),
          projectId: this.config.firebaseProjectId || String(parsed.project_id),
        });
      } else if (this.config.googleApplicationCredentials) {
        app = initializeApp({
          credential: applicationDefault(),
          projectId: this.config.firebaseProjectId,
        });
      } else {
        this.initError = "Firebase Admin credentials not configured";
        this.logger.warn("auth.firebase_unconfigured", {
          projectId: this.config.firebaseProjectId,
        });
        return;
      }

      this.auth = getAuth(app);
      this.logger.info("auth.firebase_initialized", {
        projectId: this.config.firebaseProjectId,
        credentialSource: this.config.firebaseServiceAccountJson ? "env_json" : "adc_file",
      });
    } catch (error) {
      this.initError = "Firebase Admin initialization failed";
      this.auth = null;
      this.logger.error("auth.firebase_init_failed", {
        reason: error instanceof Error ? error.name : "unknown_error",
      });
    }
  }

  async verifyIdToken(idToken: string): Promise<AuthVerificationResult> {
    if (typeof idToken !== "string" || idToken.trim().length === 0) {
      return { ok: false, code: "TOKEN_MISSING", message: "Authentication token is required." };
    }

    const token = idToken.trim();
    if (token.length < MIN_JWT_LENGTH || token.length > MAX_JWT_LENGTH || !JWT_SHAPE.test(token)) {
      return { ok: false, code: "TOKEN_MALFORMED", message: "Authentication token format is invalid." };
    }

    if (!this.auth) {
      return {
        ok: false,
        code: "AUTH_UNAVAILABLE",
        message: this.initError ?? "Authentication service is temporarily unavailable.",
      };
    }

    try {
      // checkRevoked = true enforces revoked token rejection via Firebase Admin.
      const decoded = await this.auth.verifyIdToken(token, true);
      if (!decoded.uid || typeof decoded.uid !== "string" || decoded.uid.length > 128) {
        return { ok: false, code: "TOKEN_INVALID", message: "Invalid authenticated identity." };
      }

      const nowSec = Math.floor(Date.now() / 1000);
      if (typeof decoded.exp !== "number" || decoded.exp <= nowSec) {
        return { ok: false, code: "TOKEN_EXPIRED", message: "Authentication token has expired." };
      }

      // Derive identity exclusively from the verified Firebase token (never client fields).
      const identity: AuthenticatedIdentity = {
        uid: decoded.uid,
        displayName: sanitizeDisplayName(decoded.name, decoded.uid),
        issuedAtSec: decoded.iat,
        expiresAtSec: decoded.exp,
        tokenProvider: decoded.firebase?.sign_in_provider ?? "unknown",
      };

      return { ok: true, identity };
    } catch (error) {
      const firebaseCode =
        error && typeof error === "object" && "code" in error
          ? String((error as { code?: unknown }).code)
          : "";

      if (firebaseCode === "auth/id-token-expired") {
        return { ok: false, code: "TOKEN_EXPIRED", message: "Authentication token has expired." };
      }
      if (firebaseCode === "auth/id-token-revoked") {
        return { ok: false, code: "TOKEN_REVOKED", message: "Authentication token has been revoked." };
      }
      return { ok: false, code: "TOKEN_INVALID", message: "Authentication token is invalid." };
    }
  }
}
