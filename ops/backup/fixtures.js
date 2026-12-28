// Synthetic documents only. The Compose drill does not accept a host or database URI.
function same(expected, actual) {
    if (expected !== actual) throw Error('Restored fixture differs from the original');
}
const seed = process.env.FIXTURE_STEP === 'seed';
const restored = process.env.FIXTURE_STEP === 'restored';
const testDb = restored ? new Mongo('mongodb://destination:27017').getDB(process.env.RESTORE_DATABASE)
    : new Mongo('mongodb://source:27017').getDB('aphrodite_fixture');

if (seed) {
    testDb.userData.insertOne({_id:'42', username:'test-only'});
    testDb.messages.insertOne({_id:'a', from:'42', to:'7', message:'restore this text'});
    testDb.messages.createIndex({from:1, to:1});
    testDb.stories.insertOne({_id:'story', user_id:'42', media_url:'private:000000000000000000000001'});
} else {
    same('test-only', testDb.userData.findOne({_id:'42'}).username);
    same('restore this text', testDb.messages.findOne({_id:'a'}).message);
    same(2, testDb.messages.getIndexes().length);
}
for (const bucket of ['private_story', 'room_media', 'local_assets']) {
    const files = testDb.getCollection(bucket + '.files');
    const chunks = testDb.getCollection(bucket + '.chunks');
    const id = ObjectId('000000000000000000000001');
    if (seed) {
        files.insertOne({_id:id, length:Long(5), chunkSize:3, uploadDate:new Date(),
            filename:'fixture.png', metadata:{owner:'42'}});
        chunks.createIndex({files_id:1, n:1}, {unique:true});
        chunks.insertMany([{files_id:id, n:0, data:BinData(0,'AQID')}, {files_id:id, n:1, data:BinData(0,'BAU=')}]);
    } else {
        const file = files.findOne({_id:ObjectId(testDb.stories.findOne({_id:'story'}).media_url.substring(8))});
        same('42', file.metadata.owner);
        const parts = chunks.find({files_id:file._id}).sort({n:1}).toArray();
        same(2, parts.length);
        same('AQID', EJSON.serialize(parts[0].data).$binary.base64);
        same('BAU=', EJSON.serialize(parts[1].data).$binary.base64);
        if (!chunks.getIndexes().some(index => index.unique && index.key.files_id && index.key.n)) throw Error('Missing GridFS index');
    }
}
