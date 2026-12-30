import os
from pathlib import Path
import pytest

@pytest.fixture(autouse=True)
def capture_rtk_packets(request,monkeypatch):
    if "test_water_runtime_ros.py" not in request.node.nodeid:
        yield
        return
    import websockets
    target=Path(os.environ["PAD_REPORT"])/("water-runtime-"+request.node.callspec.params["mode"]+".jsonl")
    connect=websockets.connect
    class LocalSession:
        def __init__(self,*a,**kw):
            self.inner=connect(*a,**kw)
        async def __aenter__(self):
            ws=await self.inner.__aenter__()
            original=ws.recv
            async def receive(*a,**kw):
                payload=await original(*a,**kw)
                line=payload.decode() if isinstance(payload,bytes) else payload
                log.write(line+"\n")
                return payload
            ws.recv=receive
            return ws
        async def __aexit__(self,*a):
            return await self.inner.__aexit__(*a)
    tmp=request.getfixturevalue("tmp_path")
    with target.open("w",encoding="utf-8") as log:
        monkeypatch.setattr(websockets,"connect",LocalSession)
        yield
    with target.with_suffix(".log").open("w",encoding="utf-8") as report:
        for path in tmp.glob("log/operator_runtime/*.log"):
            report.write(str(path)+"\n"+path.read_text(errors="replace")[-16000:]+"\n")
