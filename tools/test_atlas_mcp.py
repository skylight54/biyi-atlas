import json
from pathlib import Path
import tempfile
import unittest
import subprocess
import sys
from atlas_mcp import call

class BridgeChecks(unittest.TestCase):
    def test_structure_summary_does_not_require_or_return_map(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            call(root,"survey_structure",{"region":"test/1","revision":"rev"})
            req=json.loads((root/"request.json").read_text())
            self.assertEqual(req["action"],"survey_structure")
            reply={"id":req["id"],"ok":True,"structureSurvey":{"savedChunks":1}}
            (root/"response.json").write_text(json.dumps(reply))
            result=call(root,"read_map",{"request_id":req["id"]})
            self.assertEqual(len(result["content"]),1)
            self.assertEqual(json.loads(result["content"][0]["text"]),reply)

    def test_request_and_busy(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            result=call(root,"capture_map",{})
            request=json.loads((root/"request.json").read_text())
            self.assertEqual(request["action"],"capture")
            self.assertIn(request["id"],result["content"][0]["text"])
            with self.assertRaises(ValueError):call(root,"capture_map",{})
    def test_stale_and_edit_response(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            (root/"response.json").write_text(json.dumps({"id":"new","ok":True,"screenshot":False}))
            (root/"map.json").write_text("{}")
            self.assertIn("pending",call(root,"read_map",{"request_id":"old"})["content"][0]["text"])
            result=call(root,"read_map",{"request_id":"new"})
            self.assertFalse(any(x["type"]=="image" for x in result["content"]))
    def test_archived_tools_are_unavailable(self):
        from atlas_mcp import TOOLS
        names = {tool["name"] for tool in TOOLS}
        self.assertTrue({"prepare_area","publish_area","capture_map","survey_structure"} <= names)
        with tempfile.TemporaryDirectory() as tmp:
            for name in ("style_road","export_art_bundle","import_presentation"):
                self.assertNotIn(name,names)
                with self.assertRaisesRegex(ValueError,"Unknown tool"):
                    call(Path(tmp),name,{})
            self.assertFalse(list(Path(tmp).iterdir()))

    def test_stdio_handshake(self):
        with tempfile.TemporaryDirectory() as tmp:
            requests='\n'.join(json.dumps(x) for x in [{"jsonrpc":"2.0","id":1,"method":"initialize"},{"jsonrpc":"2.0","method":"notifications/initialized"},{"jsonrpc":"2.0","id":2,"method":"tools/list"}])+'\n'
            process=subprocess.run([sys.executable,str(Path(__file__).with_name("atlas_mcp.py")),"--game-dir",tmp],input=requests,text=True,capture_output=True,check=True)
            responses=[json.loads(x) for x in process.stdout.splitlines()]
            self.assertEqual(len(responses),2)
            self.assertIn("survey_structure",{tool["name"] for tool in responses[1]["result"]["tools"]})
    def test_unicode_stdio_arguments(self):
        with tempfile.TemporaryDirectory() as tmp:
            request={"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"publish_area","arguments":{"area":"落日_测试","revision":"abc"}}}
            subprocess.run([sys.executable,str(Path(__file__).with_name("atlas_mcp.py")),"--game-dir",tmp],input=json.dumps(request,ensure_ascii=False)+'\n',text=True,encoding="utf-8",capture_output=True,check=True)
            queued=json.loads((Path(tmp)/"biyi_atlas/ai_bridge/request.json").read_text(encoding="utf-8"))
            self.assertEqual(queued["area"],"落日_测试")

if __name__=="__main__":unittest.main()
