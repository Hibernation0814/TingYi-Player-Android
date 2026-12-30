"""Reject embedded weights, missing playback assets, and the wrong architecture."""
import sys,zipfile
from pathlib import Path

phone = '--phone' in sys.argv
path = Path(sys.argv[1])
expected = {'arm64-v8a'} if phone else {'arm64-v8a','x86_64'}
assert path.stat().st_size < (55 if phone else 95)*1_000_000, "Unexpected APK size"
with zipfile.ZipFile(path) as z:
    entries = z.infolist()
    names = set(z.namelist())
    assert len(entries) == len(names)
    assert z.testzip() is None, 'Bad ZIP CRC'
    abis = {n.split('/')[1] for n in names if n.startswith('lib/')}
    assert abis == expected, abis
    for abi in expected:
        required = ('tywhisper','tylang','vlc','vlcjni','onnxruntime','onnxruntime4j_jni','c++_shared')
        if abi == 'arm64-v8a':
            required += ('tycaps','tywhisper_dot','tylang_dot')
        for lib in required:
            assert 'lib/'+abi+'/lib'+lib+'.so' in names, (lib,abi)
    for v in entries:
        name = v.filename.lower()
        if name.startswith('assets/'):
            assert '/models/' not in name and not name.endswith(('.gguf','.bin','.pt','.onnx','.safetensors')), name
            assert v.file_size < 3_000_000, name
    assert {'assets/morning.mp4','assets/TSCharacters.txt','assets/TSPhrases.txt','assets/characters.txt',
            'classes.dex','AndroidManifest.xml'} <= names
    assert z.getinfo('assets/morning.mp4').compress_type == zipfile.ZIP_STORED
    print("Lite APK OK;",sorted(abis),path.stat().st_size,"bytes; zero embedded models")
