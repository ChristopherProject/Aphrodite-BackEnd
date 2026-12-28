// Local preparation only. A plain invocation validates public inputs without running any tools.
import {execFileSync} from 'node:child_process';
import {copyFileSync, lstatSync, mkdirSync, mkdtempSync, readFileSync, realpathSync,
    renameSync, rmSync, writeFileSync, existsSync} from 'node:fs';
import {dirname, isAbsolute, join, relative, sep} from 'node:path';
import {fileURLToPath} from 'node:url';

const mobile = dirname(fileURLToPath(import.meta.url));
const root = dirname(mobile);
const adapters = ['garden.js','alerts.js'];
const androidId = 'it.adrian.aphrodite';
class ReleaseError extends Error {}
function requireValue(valid, message) { if (!valid) throw new ReleaseError(message); }

export function plan(target, env) {
    requireValue(['android','ios'].includes(target), 'Choose android or ios.');
    const {APHRODITE_HOST: host, APHRODITE_VERSION: version, APHRODITE_BUILD: build} = env;
    const labels = host?.split('.') || [];
    const reserved = /(^|\.)(invalid|localhost|test|internal|local|alt|example|home\.arpa|example\.(com|net|org))$/;
    requireValue(labels.length > 1 && host.length <= 253 && !reserved.test(host) &&
        labels.every(part => /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(part)) &&
        /^[a-z]{2,63}$/.test(labels.at(-1)), 'Set APHRODITE_HOST to the public DNS hostname of the VPS.');
    requireValue(/^(0|[1-9]\d{0,3})(\.(0|[1-9]\d{0,3})){2}$/.test(version) && version !== '0.0.0',
        'Set APHRODITE_VERSION to a three-part numeric version.');
    requireValue(/^[1-9]\d{0,3}$/.test(build), 'Set APHRODITE_BUILD to a positive build number up to 9999.');
    if (target === 'android') return {target, host, version, build, id:androidId};
    const {APHRODITE_TEAM_ID: team, APHRODITE_PROFILE_UUID: profile, APHRODITE_BUNDLE_ID: id} = env;
    requireValue(/^[A-Z0-9]{10}$/.test(team), 'Configure the existing Apple team ID.');
    requireValue(/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(profile),
        'Specify the UUID of an installed distribution profile.');
    requireValue(typeof id === 'string' && /^[a-zA-Z0-9-]+(\.[a-zA-Z0-9-]+)+$/.test(id) && id.length <= 255,
        'Specify the registered iOS bundle identifier.');
    return {target, host, version, build, id, team, profile};
}

// Avoid child process diagnostics containing paths, provisioning data or build properties.
function run(tool, args, cwd, input) {
    const allowed = ['PATH','HOME','TMPDIR','LANG','LC_ALL','USER','LOGNAME','SHELL','ANDROID_HOME',
        'ANDROID_SDK_ROOT','JAVA_HOME','GRADLE_USER_HOME','DEVELOPER_DIR'];
    const env = Object.fromEntries(allowed.filter(key=>process.env[key]).map(key=>[key,process.env[key]]));
    try {
        return execFileSync(tool,args,{cwd,input,env,stdio:['pipe','pipe','pipe'],maxBuffer:128*1024*1024});
    } catch { throw new ReleaseError(tool + ' step failed. Check local prerequisites and configuration.'); }
}
export function compareAdapters(file) {
    for (const name of adapters) requireValue(file(name).equals(readFileSync(join(mobile,'shared',name))),
        'The packaged adapter differs from its tested source.');
}
export function checkAndroid(config, manifest, dex) {
    const opening = manifest.match(/<manifest\s[^>]*>/)?.[0] || '';
    const fields = new Map(Array.from(opening.matchAll(/\s([\w:.-]+)="([^"]*)"/g), ([,key,value])=>[key,value]));
    requireValue(fields.get('package') === config.id && fields.get('android:versionCode') === config.build &&
        fields.get('android:versionName') === config.version, 'Android bundle metadata mismatch.');
    // DEX strings have a ULEB128 length and a trailing zero. The host is ASCII.
    const contains = value => {
        const n = value.length;
        const length = n < 128 ? [n] : [(n & 127) | 128, n >> 7];
        return dex.includes(Buffer.from([...length,...Buffer.from(value),0]));
    };
    requireValue(!/android:debuggable="true"/.test(manifest) &&
        (contains(config.host) || contains('https://'+config.host)),
        'Expected a release build with the configured host.');
}
function android(config, work, jar) {
    const cwd = join(work,'android');
    const google = join(mobile,'android/app/google-services.json');
    if (existsSync(google)) {
        const client = JSON.parse(readFileSync(google,'utf8'));
        requireValue(client.client?.some(c=>c.client_info?.android_client_info?.package_name === config.id) &&
            !JSON.stringify(client).includes('private_key'), 'Check Firebase client configuration.');
        copyFileSync(google,join(cwd,'app/google-services.json'));
    }
    run('gradle',['--offline','--no-daemon','-PaphroditeHost='+config.host,'-PaphroditeBuild='+config.build,
        '-PaphroditeVersion='+config.version,':app:bundleRelease'],cwd);
    const bundle = join(cwd,'app/build/outputs/bundle/release/app-release.aab');
    run('java',['-jar',jar,'validate','--bundle='+bundle],cwd);
    const manifest = run('java',['-jar',jar,'dump','manifest','--bundle='+bundle,'--module=base'],cwd).toString();
    const extract = path => run('unzip',['-p',bundle,path],cwd);
    checkAndroid(config,manifest,extract('base/dex/*.dex'));
    compareAdapters(name=>extract('base/assets/'+name));
    return bundle;
}
function ios(config, work) {
    const cwd = join(work,'ios');
    const archive = join(cwd,'Aphrodite.xcarchive');
    run('xcodegen',['generate'],cwd);
    run('xcodebuild',['-quiet','-project','Aphrodite.xcodeproj','-scheme','Aphrodite','-configuration','Release',
        '-destination','generic/platform=iOS','-archivePath',archive,'-derivedDataPath','DerivedData',
        'APHRODITE_HOST='+config.host,'MARKETING_VERSION='+config.version,'CURRENT_PROJECT_VERSION='+config.build,
        'APHRODITE_APS=production','PRODUCT_BUNDLE_IDENTIFIER='+config.id,'DEVELOPMENT_TEAM='+config.team,
        'CODE_SIGN_STYLE=Manual','CODE_SIGN_IDENTITY=Apple Distribution','PROVISIONING_PROFILE_SPECIFIER='+config.profile,
        'SWIFT_TREAT_WARNINGS_AS_ERRORS=YES','archive'],cwd);
    const app = join(archive,'Products/Applications/Aphrodite.app');
    const info = JSON.parse(run('plutil',['-convert','json','-o','-',join(app,'Info.plist')],cwd));
    run('codesign',['--verify','--strict',app],cwd);
    const signed = run('codesign',['--display','--entitlements','-',app],cwd);
    const rights = JSON.parse(run('plutil',['-convert','json','-o','-','-'],cwd,signed));
    const privacy = JSON.parse(run('plutil',['-convert','json','-o','-',join(app,'PrivacyInfo.xcprivacy')],cwd));
    checkIos(config,info,rights,privacy);
    compareAdapters(name=>readFileSync(join(app,name)));
    return archive;
}
export function checkIos(config, info, rights, privacy) {
    requireValue(info.CFBundleIcons?.CFBundlePrimaryIcon?.CFBundleIconName === 'AppIcon' &&
        privacy?.NSPrivacyAccessedAPITypes?.some(entry =>
            entry.NSPrivacyAccessedAPIType === 'NSPrivacyAccessedAPICategoryUserDefaults' &&
            entry.NSPrivacyAccessedAPITypeReasons?.includes('CA92.1')),
        'Missing iOS app icon or preference declaration.');
    requireValue(info.AphroditeHost === config.host && info.WKAppBoundDomains?.length === 1 &&
        info.WKAppBoundDomains[0] === config.host && info.CFBundleIdentifier === config.id &&
        info.CFBundleVersion === config.build && info.CFBundleShortVersionString === config.version,
        'iOS archive metadata mismatch.');
    requireValue(rights['aps-environment'] === 'production' && rights['com.apple.developer.team-identifier'] === config.team
        && !rights['get-task-allow'], 'Check distribution entitlements and team.');
}

function prepare(config, output) {
    const parent = realpathSync(output);
    const path = relative(root,parent);
    requireValue(path.startsWith('..'+sep) || path === '..', 'Use a private output directory outside this repository.');
    requireValue(lstatSync(parent).isDirectory() && !(lstatSync(parent).mode & 0o077), 'Use a private directory with mode 0700.');
    const git = (...args) => run('git',args,root).toString().trim();
    requireValue(!git('status','--porcelain','--','mobile'), 'Use a clean mobile checkout.');
    const revision = git('rev-parse','HEAD');
    const jar = process.env.BUNDLETOOL_JAR;
    if (config.target === 'android') requireValue(jar && isAbsolute(jar) && lstatSync(jar).isFile(),
        'Set BUNDLETOOL_JAR to an existing absolute path.');
    else requireValue(process.platform === 'darwin', 'A Mac with the configured team is required.');
    const out = mkdtempSync(join(parent,'aphrodite-'+config.target+'-'));
    const work = join(out,'work');
    try {
        // Keep local IDE projects, credentials and unrelated files outside both builds.
        const files = git('ls-files','-z','--','mobile/'+config.target,'mobile/shared').split('\0').filter(Boolean);
        for (const file of files) {
            requireValue(lstatSync(join(root,file)).isFile(), 'Unexpected release input.');
            const into = join(work,relative(mobile,join(root,file)));
            mkdirSync(dirname(into),{recursive:true});
            copyFileSync(join(root,file),into);
        }
        const bundle = config.target === 'android' ? android(config,work,jar) : ios(config,work);
        const artifact = config.target === 'android' ? 'Aphrodite-unsigned.aab' : 'Aphrodite.xcarchive';
        renameSync(bundle,join(out,artifact));
        rmSync(work,{recursive:true});
        const {target, host, version, build, id} = config;
        writeFileSync(join(out,'build.json'),JSON.stringify({revision,target,host,version,build,id,artifact})+'\n');
        console.log('Prepared '+artifact+' under '+out);
    } catch (error) {
        rmSync(out,{recursive:true,force:true});
        throw error;
    }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
    try {
        const [target,option,output,...extra] = process.argv.slice(2);
        const config = plan(target,process.env);
        if (!option && !output && !extra.length) console.log('MOBILE_PREFLIGHT_OK '+target+' configuration only');
        else {
            requireValue(option === '--build' && output && !extra.length, 'Use --build with an existing private directory.');
            prepare(config,output);
        }
    } catch (error) {
        console.error(error instanceof ReleaseError ? error.message : 'Local release preparation failed. Check inputs and permissions.');
        process.exitCode = 1;
    }
}
