import unittest
from unittest.mock import patch
import proxy
class ProxyTests(unittest.TestCase):
    def test_valid(self):
        self.assertEqual(proxy.validate({"provider":"openai","prompt":"hello"}),("openai","hello",None))
    def test_invalid(self):
        for data in [{"provider":"other","prompt":"x"},{"provider":"gemini","prompt":""},{"provider":"gemini","prompt":"x","image":"bad"}]:
            with self.assertRaises(ValueError): proxy.validate(data)
    @patch.dict("os.environ",{"OPENAI_MODEL":"test","OPENAI_API_KEY":"test"})
    @patch("proxy.request_json",return_value={"output":[{"content":[{"type":"output_text","text":"ok"}]}]})
    def test_openai(self,request):
        self.assertEqual(proxy.generate("openai","hello",None),"ok")
        self.assertFalse(request.call_args.args[2]["store"])
    @patch.dict("os.environ",{"GEMINI_MODEL":"test","GEMINI_API_KEY":"test"})
    @patch("proxy.request_json",return_value={"candidates":[{"content":{"parts":[{"text":"ok"}]}}]})
    def test_gemini(self,request):
        self.assertEqual(proxy.generate("gemini","hello",None),"ok")
if __name__=="__main__": unittest.main()
