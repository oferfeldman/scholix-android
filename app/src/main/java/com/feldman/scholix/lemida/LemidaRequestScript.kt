package com.feldman.scholix.lemida

import org.json.JSONObject

/** One browser request, including its abort handle, lives only in the current document. */
internal object LemidaRequestScript {
    fun interactiveSignIn() = """(() => {
        if (!['https://login.microsoftonline.com', 'https://login.live.com'].includes(location.origin)) return false;
        return [...document.querySelectorAll('input:not([type="hidden"]), button, [role="button"]')]
            .some(e => !!e.getClientRects().length && !['hidden', 'collapse'].includes(getComputedStyle(e).visibility));
    })()"""

    fun signedIn(url: String) = """(() => location.origin === '${LemidaParser.BASE}'
        && location.href === ${JSONObject.quote(url)}
        && !!document.body && !document.body.classList.contains('notloggedin')
        && Number(window.M?.cfg?.userId) > 1
        && !!document.querySelector('a[href*="/login/logout.php"]'))()"""

    fun document(url: String) = """(() =>
        location.origin === '${LemidaParser.BASE}' && location.href === ${JSONObject.quote(url)}
            ? document.documentElement.outerHTML : null
    )()"""

    /** The signed-in page at [url] once it is parsed, though its images and scripts may still be loading; else null. */
    fun parsedDocument(url: String) = """(() =>
        location.origin === '${LemidaParser.BASE}' && location.href === ${JSONObject.quote(url)}
            && document.readyState !== 'loading' && !!document.body && !document.body.classList.contains('notloggedin')
            && !!document.querySelector('a[href*="/login/logout.php"]')
            ? document.documentElement.outerHTML : null
    )()"""

    fun start(slot: String, url: String, body: String) = """(() => {
        if (location.origin !== '${LemidaParser.BASE}' || new URL(${JSONObject.quote(url)}).origin !== location.origin) return false;
        const state = {controller: new AbortController(), result: null};
        window['$slot'] = state;
        fetch(${JSONObject.quote(url)}, {method: 'POST', credentials: 'same-origin', signal: state.controller.signal,
            headers: {'Content-Type': 'application/json'}, body: ${JSONObject.quote(body)}})
          .then(async r => {
              const result = {status:r.status, url:r.url, body:await r.text()};
              if (window['$slot'] === state) state.result = result;
          })
          .catch(() => {if (window['$slot'] === state) state.result = {error:true};});
        return true;
    })()"""

    fun poll(slot: String) = """JSON.stringify(
        location.origin !== '${LemidaParser.BASE}' ? {verification:true} :
        !window['$slot'] ? {lost:true} : window['$slot'].result
    )"""

    fun cleanup(slot: String) = """(() => {
        const state = window['$slot'];
        delete window['$slot'];
        if (state) state.controller.abort();
    })()"""
}
