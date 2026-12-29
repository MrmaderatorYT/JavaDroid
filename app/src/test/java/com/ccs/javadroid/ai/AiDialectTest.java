package com.ccs.javadroid.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class AiDialectTest {

    private static final String TOOLS_JSON = "[{'name':'readFile','description':'Reads',"
            + "'parameters':{'type':'object','properties':{'path':{'type':'string'}}}}]";
    private static final List<ChatMessage> TALK = Arrays.asList(new ChatMessage("stray", false),
            new ChatMessage("hi", true), new ChatMessage("", false), new ChatMessage("hello", false),
            new ChatMessage("read A", true));

    @Test public void claudeRunsToolsAndGetsItsOwnTurnBack() throws Exception {
        ClaudeDialect claude = new ClaudeDialect();
        JSONArray talk = claude.conversation(TALK);
        assertEquals(3, talk.length());
        assertEquals("user", talk.getJSONObject(0).getString("role"));

        JSONObject body = claude.request("claude-opus-5-6", "be brief", talk, new JSONArray(TOOLS_JSON));
        assertEquals("be brief", body.getString("system"));
        assertEquals("default", body.getString("fallbacks"));
        assertTrue(claude.headers("k", "claude-opus-5-6").containsKey("anthropic-beta"));
        assertEquals("object", body.getJSONArray("tools").getJSONObject(0).getJSONObject("input_schema")
                .getString("type"));
        assertFalse(claude.request("claude-haiku-5-5", "", talk, null).has("fallbacks"));
        assertFalse(claude.headers("k", "claude-haiku-5-5").containsKey("anthropic-beta"));

        String content = "[{'type':'thinking','thinking':'','signature':'s'},{'type':'text','text':'Looking'},"
                + "{'type':'tool_use','id':'t1','name':'readFile','input':{'path':'A'}},"
                + "{'type':'tool_use','id':'t2','name':'readFile','input':{'path':'B'}}]";
        AiDialect.Reply reply = claude.read(new JSONObject("{'stop_reason':'tool_use','content':" + content + "}"));
        assertEquals("Looking", reply.text);
        assertEquals(2, reply.calls.size());
        assertEquals("A", reply.calls.get(0).arguments.getString("path"));
        assertEquals(new JSONArray(content).toString(), reply.turn.getJSONObject(0).getJSONArray("content").toString());

        talk.put(reply.turn.get(0));
        claude.addResults(talk, reply.calls, Arrays.asList("a", "b"));
        assertEquals(5, talk.length());
        JSONArray results = talk.getJSONObject(4).getJSONArray("content");
        assertEquals("t2", results.getJSONObject(1).getString("tool_use_id"));
        assertEquals("b", results.getJSONObject(1).getString("content"));
    }

    @Test public void claudeCallsCutShortAreNotRun() throws Exception {
        AiDialect.Reply cut = new ClaudeDialect().read(new JSONObject("{'stop_reason':'max_tokens','content':["
                + "{'type':'tool_use','id':'t','name':'editFile','input':{}}]}"));
        assertTrue(cut.calls.isEmpty());
        assertTrue(new ClaudeDialect().read(new JSONObject("{'stop_reason':'refusal','content':[]}")).refused);
    }

    @Test public void openAiKeepsArgumentsAsText() throws Exception {
        OpenAiDialect openAi = new OpenAiDialect(0);
        JSONArray talk = openAi.conversation(TALK);
        JSONObject body = openAi.request("gpt-5", "sys", talk, new JSONArray(TOOLS_JSON));
        assertEquals("system", body.getJSONArray("messages").getJSONObject(0).getString("role"));
        assertEquals(4, body.getJSONArray("messages").length());
        assertEquals(3, talk.length());
        assertFalse(body.has("max_tokens"));
        assertEquals("readFile", body.getJSONArray("tools").getJSONObject(0).getJSONObject("function")
                .getString("name"));

        AiDialect.Reply reply = openAi.read(new JSONObject("{'choices':[{'finish_reason':'tool_calls','message':"
                + "{'role':'assistant','content':null,'tool_calls':["
                + "{'id':'1','type':'function','function':{'name':'readFile','arguments':'{\\'path\\':\\'A\\'}'}},"
                + "{'id':'2','type':'function','function':{'name':'readFile','arguments':'{\\'pa'}}]}}]}"));
        assertEquals("", reply.text);
        assertEquals("A", reply.calls.get(0).arguments.getString("path"));
        assertNull(reply.calls.get(1).arguments);
        openAi.addResults(talk, reply.calls, Arrays.asList("a", "again"));
        assertEquals("2", talk.getJSONObject(4).getString("tool_call_id"));
    }

    @Test public void responsesGetEveryItemBack() throws Exception {
        ResponsesDialect openAi = new ResponsesDialect();
        JSONArray talk = openAi.conversation(TALK);
        JSONObject body = openAi.request("gpt-6.2-sol", "sys", talk, new JSONArray(TOOLS_JSON));
        assertEquals("sys", body.getString("instructions"));
        assertFalse(body.getBoolean("store"));
        assertEquals("readFile", body.getJSONArray("tools").getJSONObject(0).getString("name"));
        AiDialect.Reply reply = openAi.read(new JSONObject("{'status':'completed','error':null,"
                + "'incomplete_details':null,'output':[{'type':'reasoning','id':'r','encrypted_content':'x'},"
                + "{'type':'message','role':'assistant','content':[{'type':'output_text','text':'On it'}]},"
                + "{'type':'function_call','id':'f','call_id':'c','name':'readFile',"
                + "'arguments':'{\\'path\\':\\'A\\'}'}]}"));
        assertEquals("On it", reply.text);
        assertEquals(3, reply.turn.length());
        assertEquals("A", reply.calls.get(0).arguments.getString("path"));
        openAi.addResults(talk, reply.calls, Collections.singletonList("a"));
        assertEquals("c", talk.getJSONObject(3).getString("call_id"));
        AiDialect.Reply cut = openAi.read(new JSONObject("{'status':'incomplete','incomplete_details':"
                + "{'reason':'max_output_tokens'},'output':[]}"));
        assertEquals("max_output_tokens", cut.stop);
    }

    @Test public void deepSeekIsToldWhatWasSaid() throws Exception {
        JSONArray talk = new DeepSeekDialect().conversation(TALK);
        assertEquals(1, talk.length());
        String text = talk.getJSONObject(0).getString("content");
        assertTrue(text, text.contains("You: hello") && text.endsWith("read A"));
    }

    @Test public void openAiServerAtHomeNeedsNoKey() throws Exception {
        assertTrue(new OpenAiDialect(0).headers("", "m").isEmpty());
        assertEquals("Bearer k", new OpenAiDialect(0).headers("k", "m").get("Authorization"));
    }

    @Test public void geminiReturnsSignaturesAndSkipsThoughts() throws Exception {
        GeminiDialect gemini = new GeminiDialect();
        JSONArray talk = gemini.conversation(TALK);
        assertEquals("model", talk.getJSONObject(1).getString("role"));
        assertEquals(1, gemini.request("gemini-x", "s", talk, new JSONArray(TOOLS_JSON)).getJSONArray("tools")
                .getJSONObject(0).getJSONArray("functionDeclarations").length());
        AiDialect.Reply reply = gemini.read(new JSONObject("{'candidates':[{'finishReason':'STOP','content':"
                + "{'role':'model','parts':[{'thought':true,'text':'hm'},{'text':'ok'},"
                + "{'functionCall':{'name':'readFile','args':{'path':'A'}},'thoughtSignature':'sig'}]}}]}"));
        assertEquals("ok", reply.text);
        assertEquals("sig", reply.turn.getJSONObject(0).getJSONArray("parts").getJSONObject(2).getString("thoughtSignature"));
        gemini.addResults(talk, reply.calls, Collections.singletonList("a"));
        assertEquals("a", talk.getJSONObject(3).getJSONArray("parts").getJSONObject(0)
                .getJSONObject("functionResponse").getJSONObject("response").getString("result"));
        assertTrue(gemini.read(new JSONObject("{'promptFeedback':{'blockReason':'SAFETY'}}")).refused);
    }

    @Test public void listingsKeepOnlyWhatCanChat() throws Exception {
        List<AiDialect.Model> openAi = new OpenAiDialect(0).models(new JSONObject("{'data':["
                + "{'id':'gpt-4','created':1},{'id':'text-embedding-3','created':9},{'id':'gpt-5','created':5},"
                + "{'id':'llama3:8b-instruct-q4_0','created':0},"
                + "{'id':'x/plain','created':7,'supported_parameters':['temperature']}]}"));
        assertEquals(3, openAi.size());
        assertEquals("gpt-5", AiProvider.OPENAI.choose(openAi));
        List<AiDialect.Model> gemini = new GeminiDialect().models(new JSONObject("{'models':["
                + "{'name':'models/gemini-2.5-flash-image','supportedGenerationMethods':['generateContent']},"
                + "{'name':'models/gemini-3.1-flash','displayName':'F','supportedGenerationMethods':['generateContent']},"
                + "{'name':'models/embedding-001','supportedGenerationMethods':['embedContent']}]}"));
        assertEquals(1, gemini.size());
        assertEquals("gemini-3.1-flash", AiProvider.GEMINI.choose(gemini));
        assertEquals("", AiProvider.CUSTOM.choose(Collections.emptyList()));
    }

    @Test public void tidiesWhatIsPasted() throws Exception {
        assertEquals("sk-1", AiSettings.tidyKey(" OPENAI_API_KEY=\"sk-1\"\n"));
        assertEquals("abc=", AiSettings.tidyKey("abc="));
        assertEquals("http://localhost:11434/v1", AiSettings.tidyAddress("localhost:11434/"));
        assertEquals("https://ai.example/v1", AiSettings.tidyAddress("https://ai.example/v1/chat/completions"));
        assertEquals("", AiSettings.tidyAddress("  "));
    }

    @Test public void errorsAreReadInAnyShape() throws Exception {
        assertEquals("bad key", AiClient.detail("{\"error\":{\"message\":\"bad key\"}}"));
        assertEquals("no model", AiClient.detail("{\"error\":\"no model\"}"));
        assertEquals("quota", AiClient.detail("[{\"error\":{\"message\":\"quota\"}}]"));
        assertEquals("<html>", AiClient.detail("<html>"));
    }
}
