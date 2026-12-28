// Executed only when the private MongoDB volume is first initialized.
const password = process.env.APP_DB_PASSWORD;
if (!password || !/^[0-9a-f]{64}$/.test(password)) throw new Error('Missing application database password');
db.getSiblingDB('aphrodite').createUser({
    user: 'aphrodite', pwd: password,
    roles: [{role: 'readWrite', db: 'aphrodite'}]
});
