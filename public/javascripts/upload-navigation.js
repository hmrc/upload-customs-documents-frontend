// Keeps the upload page out of the browser's session history.
//
// Without this, uploads and removals push a new page to the navigation history.
(function () {
  "use strict";

  function replaceNavigation(url) {
    window.location.replace(url);
  }

  function initRemoveLinks() {
    var links = document.querySelectorAll("a[data-replace-nav]");
    for (var i = 0; i < links.length; i++) {
      links[i].addEventListener("click", function (event) {
        event.preventDefault();
        replaceNavigation(this.href);
      });
    }
  }

  function initUploadForm() {
    var form = document.querySelector("form[data-upload-form]");
    if (!form) return;

    var key = form.getAttribute("data-upload-key");
    var postedUrl = form.getAttribute("data-file-posted-url");
    var nextUploadUrl = form.getAttribute("data-next-upload-url");
    var maximumBytes = parseInt(form.getAttribute("data-maximum-file-size-bytes"), 10);
    if (!key || !postedUrl) return;

    form.addEventListener("submit", function (event) {
      var input = form.querySelector('input[type="file"]');
      var files = input && input.files;

      var firstFile = files && files[0];
      if (!firstFile || firstFile.size < 1) return;
      if (maximumBytes && firstFile.size > maximumBytes) return;

      event.preventDefault();
      setBusy(form, true);

      var allFiles = Array.prototype.slice.call(files);

      if (allFiles.length === 1 || !nextUploadUrl || !window.fetch) {
        window
          .fetch(form.action, {
            method: "POST",
            body: buildFormDataFromForm(form, firstFile),
            mode: "cors",
            redirect: "manual"
          })
          .then(function (response) {
            if (response.type === "opaqueredirect") {
              replaceNavigation(postedUrl + "?key=" + encodeURIComponent(key));
            } else {
              fallbackToNativeSubmit(form);
            }
          })
          .catch(function () {
            fallbackToNativeSubmit(form);
          });
        return;
      }

      fetchS3Upload(form.action, buildFormDataFromForm(form, firstFile))
        .then(function () {
          return uploadRemainingFiles(allFiles, 1, key, nextUploadUrl, maximumBytes, postedUrl);
        })
        .catch(function () {
          fallbackToNativeSubmit(form);
        });
    });
  }

  function buildFormDataFromForm(form, file) {
    var formData = new FormData();
    var inputs = form.querySelectorAll('input[type="hidden"]');
    for (var i = 0; i < inputs.length; i++) {
      formData.append(inputs[i].name, inputs[i].value);
    }
    formData.append("file", file);
    return formData;
  }

  function buildFormDataFromFields(fields, file) {
    var formData = new FormData();
    for (var fieldKey in fields) {
      if (Object.prototype.hasOwnProperty.call(fields, fieldKey)) {
        formData.append(fieldKey, fields[fieldKey]);
      }
    }
    formData.append("file", file);
    return formData;
  }

  function fetchS3Upload(action, formData) {
    return window.fetch(action, {
      method: "POST",
      body: formData,
      mode: "cors",
      redirect: "manual"
    }).then(function (response) {
      if (response.type !== "opaqueredirect") {
        throw new Error("Unexpected S3 response");
      }
    });
  }

  function uploadRemainingFiles(allFiles, index, prevKey, nextUploadUrl, maximumBytes, postedUrl) {
    if (index >= allFiles.length) {
      replaceNavigation(postedUrl + "?key=" + encodeURIComponent(prevKey));
      return Promise.resolve();
    }

    var file = allFiles[index];

    if (!file || file.size < 1 || (maximumBytes && file.size > maximumBytes)) {
      return uploadRemainingFiles(allFiles, index + 1, prevKey, nextUploadUrl, maximumBytes, postedUrl);
    }

    return window
      .fetch(nextUploadUrl + "?key=" + encodeURIComponent(prevKey))
      .then(function (response) {
        if (!response.ok) {
          replaceNavigation(postedUrl + "?key=" + encodeURIComponent(prevKey));
          return null;
        }
        return response.json();
      })
      .then(function (uploadRequest) {
        if (!uploadRequest) return;
        var newKey = uploadRequest.fields && uploadRequest.fields.key;
        if (!newKey) {
          replaceNavigation(postedUrl + "?key=" + encodeURIComponent(prevKey));
          return;
        }
        return fetchS3Upload(uploadRequest.href, buildFormDataFromFields(uploadRequest.fields, file)).then(
          function () {
            return uploadRemainingFiles(allFiles, index + 1, newKey, nextUploadUrl, maximumBytes, postedUrl);
          }
        );
      });
  }

  function fallbackToNativeSubmit(form) {
    setBusy(form, false);
    form.submit();
  }

  function setBusy(form, busy) {
    var button = form.querySelector("button");
    if (button) button.disabled = busy;
    form.setAttribute("aria-busy", busy ? "true" : "false");
  }

  function init() {
    initRemoveLinks();
    if (window.fetch && window.FormData) initUploadForm();
  }

  if (document.readyState !== "loading") {
    init();
  } else {
    document.addEventListener("DOMContentLoaded", init);
  }
})();
