// Shared workstations keep no new message content or identity keys on disk.
window.DevicePrivacy = {
    get shared() { return localStorage.getItem('aphrodite.shared') === '1'; }
};
