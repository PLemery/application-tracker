// Adds the CSRF header (from the <meta> tags in layout :: head) to every htmx request.
document.addEventListener("htmx:configRequest", function (event) {
  var token = document.querySelector('meta[name="_csrf"]');
  var header = document.querySelector('meta[name="_csrf_header"]');
  if (token && header) {
    event.detail.headers[header.getAttribute("content")] = token.getAttribute("content");
  }
});

// htmx doesn't swap 403 or 5xx responses (layout's htmx-config), so without this a failed click
// would look like nothing happened. 401 is left alone: it carries HX-Redirect to the login page.
// 400/409/422 never get here: they are swapped as normal responses with their own message.
var HTMX_ERROR_MESSAGE = "Something went wrong. Reload the page and try again.";

document.addEventListener("htmx:responseError", function (event) {
  var xhr = event.detail && event.detail.xhr;
  if (xhr && xhr.status === 401) {
    return;
  }
  showFlashError(HTMX_ERROR_MESSAGE);
});

// No response at all: the network dropped, or the free instance is still waking up.
document.addEventListener("htmx:sendError", function () {
  showFlashError(HTMX_ERROR_MESSAGE);
});

// Shows the message in the page's flash area (layout :: flash), reusing its styling; repeated
// errors reuse the same element instead of stacking.
function showFlashError(text) {
  var flash = document.querySelector(".app-flash");
  var container = flash || document.querySelector("main");
  if (!container) {
    return;
  }
  var alert = container.querySelector("[data-htmx-error]");
  if (!alert) {
    alert = document.createElement("p");
    alert.className = "app-flash-error";
    alert.setAttribute("role", "alert");
    alert.setAttribute("data-htmx-error", "");
    container.insertBefore(alert, container.firstChild);
  }
  alert.textContent = text;
  alert.scrollIntoView({ block: "nearest" });
}
