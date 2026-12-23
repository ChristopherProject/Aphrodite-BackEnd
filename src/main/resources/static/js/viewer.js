// Expose the identity rendered by the JSP without relying on inline scripts.
(function () {
    const meId = document.currentScript.dataset.userId;
    window.APHRODITE = { meId, meUsername: meId };
})();
