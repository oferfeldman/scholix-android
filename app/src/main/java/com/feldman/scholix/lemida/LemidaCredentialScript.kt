package com.feldman.scholix.lemida

import org.json.JSONObject

/** Credential entry is confined to Microsoft's top-level HTTPS document. */
internal object LemidaCredentialScript {
    fun probe(email: String?) = script("probe", email, null)
    fun selectedAccount() = """
        (() => {
          if (window.top !== window || location.origin !== 'https://login.microsoftonline.com') return null;
          const display = document.querySelector('#displayName');
          if (!display || !display.getClientRects().length || ['hidden', 'collapse'].includes(getComputedStyle(display).visibility)) return null;
          const email = display.textContent.trim();
          return /^[^\s@]+@[^\s@]+\.[^\s@]+${'$'}/.test(email) ? email : null;
        })()
    """.trimIndent()
    /**
     * Runs at document start on Microsoft's sign-in page only. When the user submits a password
     * they typed, it is handed to the app once so Scholix can offer to remember it; nothing is
     * sent anywhere else, and the app keeps it in memory until the user decides.
     */
    fun captureTyped() = """
        (() => {
          if (window.top !== window || location.origin !== 'https://login.microsoftonline.com' || !window.ScholixSignIn) return;
          const send = () => {
            const field = document.querySelector('#i0118');
            const display = document.querySelector('#displayName');
            const username = document.querySelector('#i0116, input[name="loginfmt"]');
            const email = (display && display.textContent.trim()) || (username && username.value.trim()) || '';
            if (!field || !field.value || !email) return;
            ScholixSignIn.postMessage(JSON.stringify({email, password: field.value}));
          };
          document.addEventListener('click', e => { if (e.target instanceof Element && e.target.closest('#idSIButton9')) send(); }, true);
          document.addEventListener('keydown', e => { if (e.key === 'Enter' && e.target instanceof Element && e.target.id === 'i0118') send(); }, true);
          document.addEventListener('submit', send, true);
        })()
    """.trimIndent()
    fun submit(action: String, email: String, password: String): String {
        require(action in setOf("account", "email", "password", "kmsi"))
        return script(action, email, if (action == "password") password else null)
    }

    private fun script(action: String, email: String?, password: String?): String {
        val emailJson = email?.let(JSONObject::quote) ?: "null"
        val passwordJson = password?.let(JSONObject::quote) ?: "null"
        return """
            (() => {
              const action = '$action', email = $emailJson, password = $passwordJson;
              const result = value => action === 'probe' ? value : false;
              if (window.top !== window || location.origin !== 'https://login.microsoftonline.com') return result('other');
              const visible = e => { if (!e || !e.getClientRects().length) return false; const s = getComputedStyle(e); if (['hidden', 'collapse'].includes(s.visibility) || s.opacity === '0') return false; const r = e.getBoundingClientRect(); return r.width > 1 && r.height > 1 && r.right + scrollX > 0 && r.bottom + scrollY > 0 && r.left + scrollX < document.documentElement.scrollWidth && !e.closest('.moveOffScreen'); };
              const enabled = e => visible(e) && !e.matches(':disabled') && !e.closest('[aria-disabled="true"], [inert]');
              const captcha = [...document.querySelectorAll('[id*="captcha" i], iframe[src*="captcha" i], iframe[src*="arkose" i]')].some(visible);
              const error = [...document.querySelectorAll('#passwordError, #usernameError, #errorText')].some(e => visible(e) && e.textContent.trim());
              if (captcha || error) return result('blocked');
              const display = document.querySelector('#displayName');
              const normalize = value => value.trim().toLowerCase();
              if (email && visible(display) && normalize(display.textContent) !== normalize(email)) return result('mismatch');
              const picker = document.querySelector('#tilesHolder');
              if (visible(picker)) {
                // Microsoft's account component binds session.unsafe_name to data-test-id.
                const matches = [...picker.querySelectorAll('[role="button"][data-test-id]')]
                  .filter(e => enabled(e) && email && normalize(e.getAttribute('data-test-id')) === normalize(email));
                if (matches.length !== 1) return result('missing-account');
                if (action === 'probe') return 'account';
                if (action !== 'account') return false;
                matches[0].click(); return true;
              }
              const emailField = document.querySelector('#i0116, input[name="loginfmt"]');
              const passwordField = document.querySelector('#i0118');
              const next = document.querySelector('#idSIButton9');
              // "Stay signed in?": Yes keeps Microsoft's session for the next automatic sign-in.
              const kmsi = document.querySelector('#KmsiCheckboxField');
              const typing = [...document.querySelectorAll('input[type="text"], input[type="email"], input[type="password"], input[type="tel"], input:not([type])')].some(visible);
              if (kmsi && !typing && visible(document.querySelector('#idBtn_Back'))) {
                if (!enabled(next)) return result('waiting');
                if (action === 'probe') return 'kmsi';
                if (action !== 'kmsi') return false;
                next.click(); return true;
              }
              let kind, input, value;
              // Bar-Ilan's username page also renders the password box (for password managers), so
              // the username step comes first whenever its field shows. A password page without an
              // account name shown is not a mismatch; only a different shown account is.
              if (visible(emailField)) {
                kind = 'email'; input = emailField; value = email;
                if (email && input.value && normalize(input.value) !== normalize(email)) return result('mismatch');
              } else if (visible(passwordField)) {
                const account = visible(display) ? display.textContent : '';
                if (email && normalize(account) && normalize(account) !== normalize(email)) return result('mismatch');
                kind = 'password'; input = passwordField; value = password;
              } else return result('other');
              if (!enabled(input) || input.readOnly || !enabled(next)) return result('waiting');
              if (action === 'probe') return kind;
              if (kind !== action || !value || (input.value && (kind === 'password' ? input.value !== value : normalize(input.value) !== normalize(value)))) return false;
              const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
              setter.call(input, value);
              input.dispatchEvent(new Event('input', {bubbles: true}));
              input.dispatchEvent(new Event('change', {bubbles: true}));
              if (!input.isConnected || !next.isConnected || !enabled(input) || input.readOnly || !enabled(next) || input.value !== value) return false;
              next.click(); return true;
            })()
        """.trimIndent()
    }
}
