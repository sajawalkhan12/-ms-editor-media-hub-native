const corsHeaders = {"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, apikey, content-type, x-client-info","Access-Control-Allow-Methods":"POST, OPTIONS"};
function json(body:unknown,status=200){return new Response(JSON.stringify(body),{status,headers:{...corsHeaders,"Content-Type":"application/json"}})}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:corsHeaders});
 if(req.method!=="POST")return json({error:"Method not allowed."},405);
 const auth=(req.headers.get("Authorization")??"").replace(/^Bearer\s+/i,"").trim();
 if(!auth)return json({error:"Please sign in again to use AI Help."},401);
 const url=Deno.env.get("SUPABASE_URL")??"";let keys:Record<string,string>={};try{keys=JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS")??"{}")}catch{}
 const pub=Deno.env.get("SUPABASE_ANON_KEY")??keys.default??Deno.env.get("SUPABASE_PUBLISHABLE_KEY")??"";
 if(!url||!pub)return json({error:"Support service is not configured."},503);
 const verified=await fetch(url+"/auth/v1/user",{headers:{apikey:pub,Authorization:"Bearer "+auth}});
 if(!verified.ok)return json({error:"Your login session expired. Please sign in again."},401);
 const apiKey=Deno.env.get("OPENAI_API_KEY");if(!apiKey)return json({error:"AI Help is not activated yet. Configure its secure key in Supabase Edge Function secrets."},503);
 let body:{messages?:unknown;image_data_url?:unknown};try{body=await req.json()}catch{return json({error:"Invalid request."},400)}
 if(!Array.isArray(body.messages)||body.messages.length<1||body.messages.length>10)return json({error:"Please send a short chat message."},400);
 const msgs:Array<{role:"user"|"assistant";content:string}>=[];
 for(const item of body.messages){if(!item||typeof item!=="object")return json({error:"Invalid message."},400);const m=item as Record<string,unknown>;if((m.role!=="user"&&m.role!=="assistant")||typeof m.content!=="string"||!m.content.trim())return json({error:"Invalid message."},400);msgs.push({role:m.role,content:m.content.slice(0,2000)})}
 let image="";if(body.image_data_url!==undefined){if(typeof body.image_data_url!=="string"||!/^data:image\/(jpeg|png|webp);base64,/i.test(body.image_data_url)||body.image_data_url.length>4200000)return json({error:"Screenshot format or size is not supported. Attach a smaller image."},400);image=body.image_data_url}
 const input=msgs.map((m,i)=>{const content:Array<Record<string,unknown>>=[{type:"input_text",text:m.content}];if(i===msgs.length-1&&image&&m.role==="user")content.push({type:"input_image",image_url:image,detail:"high"});return{role:m.role,content}});
 const response=await fetch("https://api.openai.com/v1/responses",{method:"POST",headers:{Authorization:"Bearer "+apiKey,"Content-Type":"application/json"},body:JSON.stringify({model:"gpt-5.4-mini",instructions:"You are MS Editor Media Hub's support assistant. Help with app login, signup, email confirmation, profile, posts, uploads, notifications, language and app usage. Give clear step-by-step answers in the user's language. Inspect attached screenshots carefully. Never ask for passwords, one-time codes, API keys or private recovery links. Do not claim you changed settings or fixed anything unless the user completed the action. Direct account changes to the app's secure Reset Password, Change Password or Change Account Email controls. Be concise and practical.",input,max_output_tokens:650,store:false}),signal:AbortSignal.timeout(65000)});
 if(!response.ok){const details=await response.text();console.error("AI provider error",response.status,details.slice(0,350));return json({error:"AI Help could not answer right now. Please try again shortly."},502)}
 const result=await response.json();let reply=typeof result.output_text==="string"?result.output_text.trim():"";
 if(!reply){const parts:string[]=[];for(const item of result.output??[])if(item?.type==="message"&&Array.isArray(item.content))for(const part of item.content)if(part?.type==="output_text"&&typeof part.text==="string")parts.push(part.text);reply=parts.join("\n").trim()}
 return reply?json({reply:reply.slice(0,6000)}):json({error:"AI Help returned an empty response."},502);
});
