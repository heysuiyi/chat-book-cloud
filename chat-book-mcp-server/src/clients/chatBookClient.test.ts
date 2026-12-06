import assert from "node:assert/strict";
import test from "node:test";
import { loadConfig } from "../config.js";
import { ChatBookClient } from "./chatBookClient.js";

const client = new ChatBookClient(loadConfig({ CHAT_BOOK_MCP_TOKEN: "test-token" }));
const draft = { title: "Draft", content: "Content" };

test("returns only the fields defined by the MCP draft receipt", async (t) => {
  t.mock.method(globalThis, "fetch", async () => Response.json({
    code: 200,
    data: { draftId: 42, versionNo: 1, status: "DRAFT", authorId: 7, content: "internal" }
  }));

  assert.deepEqual(await client.createArticleDraft(draft), { draftId: 42, versionNo: 1, status: "DRAFT" });
});

test("does not include server diagnostics in an MCP error", async (t) => {
  t.mock.method(globalThis, "fetch", async () => Response.json({
    code: 503, msg: "internal diagnostic", data: null
  }));

  await assert.rejects(client.createArticleDraft(draft), { message: "Chat Book API is temporarily unavailable" });
});
