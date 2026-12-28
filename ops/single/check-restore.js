// Test-only mongosh fixture for check.sh. Both databases live in its disposable project.
const config = path => JSON.parse(require('fs').readFileSync(path, 'utf8')).uri;
const source = new Mongo(config(process.env.MONGO_CONFIG)).getDB('aphrodite');
const target = 'aphrodite_restore_rehearsal';
const check = ok => { if (!ok) throw Error('Garden recovery fixture mismatch'); };
const room = '000000000000000000000042';
const file = ObjectId('000000000000000000000043');
const members = ['test-host', 'test-guest'];
const chunks = ['AQID', 'BAU='];
const bytes = db => db.getCollection('local_assets.chunks');

function verify(database) {
    const row = database.groups.findOne({_id:room});
    check(row?.garden.capacity === 3 && row.garden.area === 'bergamo');
    check(JSON.stringify(row.members) === JSON.stringify(members));
    check(row.garden.attended.length === 2 && row.garden.solo[0] === members[1]);
    check(database.groups.getIndexes().some(i => i.key['garden.start'] && i.key['garden.end']));
    const meta = database.getCollection('local_assets.files').findOne({_id:file});
    check(meta.filename === 'rehearsal.bin' && Number(meta.length) === 5 && meta.chunkSize === 3);
    const parts = bytes(database).find({files_id:file}).sort({n:1}).toArray();
    check(parts.length === chunks.length);
    parts.forEach((part, i) => check(part.n === i && EJSON.serialize(part.data).$binary.base64 === chunks[i]));
}

if (process.env.FIXTURE_STEP === 'seed') {
    check(!source.userData.findOne({}) && !source.groups.findOne({}));
    const start = Date.now() - 3600000;
    source.groups.insertOne({_id:room, owner_id:members[0], members, writers:members, name:'Rehearsal',
        is_channel:false, garden:{start:Long(start), end:Long(start + 1800000), duration:30, interest:'gaming',
            area:'bergamo', capacity:3, soloSeats:1, solo:[members[1]], attended:members, remind:[], micOptional:true}});
    source.getCollection('local_assets.files').insertOne({_id:file, length:Long(5), chunkSize:3,
        uploadDate:new Date(), filename:'rehearsal.bin'});
    bytes(source).insertMany(chunks.map((value, n) => ({files_id:file, n, data:BinData(0, value)})));
} else {
    check(process.env.FIXTURE_STEP === 'restored' && process.env.RESTORE_DATABASE === target);
    const recovery = new Mongo(config(process.env.RESTORE_MONGO_CONFIG)).getDB(target);
    check(recovery.getCollection('_aphrodite_restore_reservation').findOne({_id:'reserved'}));
    verify(recovery);
}
verify(source);
