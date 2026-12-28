// Executed by mongosh with --nodb. Read the URI from the protected tools file.
const fs = require('fs');
const env = process.env;
const config = JSON.parse(fs.readFileSync(env.MONGO_CONFIG, 'utf8'));
if (typeof config.uri !== 'string' || Object.keys(config).length !== 1) throw Error('Expected only a MongoDB URI');
const client = new Mongo(config.uri);
const inventory = env.BUNDLE + '/collections.json';
const source = env.MONGO_STEP === 'inventory' || env.MONGO_STEP === 'confirm';
const application = client.getDB(source ? env.DATABASE : env.RESTORE_DATABASE);
const marker = '_aphrodite_restore_reservation';

function snapshot() {
    const rows = [];
    for (const {name} of application.getCollectionInfos({type:'collection'})) {
        if (name.startsWith('system.') || name === marker) continue;
        const collection = application.getCollection(name);
        const indexes = collection.getIndexes();
        // MongoDB can expire short-lived rows while the database is being restored.
        const ttl = indexes.some(index => index.expireAfterSeconds !== undefined);
        rows.push({name, indexes: indexes.map(index => index.name).sort(), count: ttl ? null : collection.countDocuments({})});
    }
    if (!rows.some(row => row.name === 'userData')) throw Error('Not an initialized Aphrodite database');
    return JSON.stringify(rows.sort((a,b) => a.name.localeCompare(b.name)));
}

switch (env.MONGO_STEP) {
    case 'inventory':
        fs.writeFileSync(inventory, snapshot());
        break;
    case 'reserve':
        if (application.getCollectionNames().length) throw Error('Restore database is occupied');
        // Concurrent drills cannot both claim this target. No collection is ever dropped.
        application.getCollection(marker).insertOne({_id: 'reserved', created: new Date()});
        break;
    case 'confirm':
    case 'verify':
        if (snapshot() !== fs.readFileSync(inventory, 'utf8')) {
            throw Error('Collection, index or count mismatch. Check the write pause and repeat on a new target.');
        }
        break;
    default:
        throw Error('Unsupported database step');
}
