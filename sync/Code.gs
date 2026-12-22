/**
 * AutoTask free URL sync endpoint (Google Apps Script).
 * Deploy as Web app: Execute as "Me", access "Anyone".
 * Replace SYNC_KEY with a long random secret shared only with your devices.
 */
const SYNC_KEY = "REPLACE_WITH_A_LONG_RANDOM_GROUP_KEY";
const CONFIG_PROPERTY = "AUTOTASK_URL_CONFIG";

function doPost(e) {
  try {
    const request = JSON.parse((e && e.postData && e.postData.contents) || "{}");
    if (!SYNC_KEY || SYNC_KEY.indexOf("REPLACE_WITH_") === 0 || request.key !== SYNC_KEY) {
      return output({ok:false, error:"認証に失敗しました"});
    }
    const props = PropertiesService.getScriptProperties();
    if (request.action === "set") {
      const url1 = String(request.url1 || "").trim();
      const url2 = String(request.url2 || "").trim();
      if (!/^https?:\/\//i.test(url1) || !/^https?:\/\//i.test(url2)) {
        return output({ok:false, error:"URL形式が正しくありません"});
      }
      const previous = JSON.parse(props.getProperty(CONFIG_PROPERTY) || "{}");
      const config = {url1:url1, url2:url2, revision:Number(previous.revision || 0) + 1, updatedAt:new Date().toISOString()};
      props.setProperty(CONFIG_PROPERTY, JSON.stringify(config));
      return output({ok:true, revision:config.revision});
    }
    if (request.action === "get") {
      const config = JSON.parse(props.getProperty(CONFIG_PROPERTY) || "{}");
      if (!config.url1 || !config.url2) return output({ok:false, error:"親機からURLがまだ登録されていません"});
      return output({ok:true, url1:config.url1, url2:config.url2, revision:Number(config.revision || 0)});
    }
    return output({ok:false, error:"不明な操作です"});
  } catch (err) {
    return output({ok:false, error:String(err)});
  }
}
function output(value) {
  return ContentService.createTextOutput(JSON.stringify(value)).setMimeType(ContentService.MimeType.JSON);
}
