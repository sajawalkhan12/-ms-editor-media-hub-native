const corsHeaders = {"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, apikey, content-type, x-client-info","Access-Control-Allow-Methods":"POST, OPTIONS"};
function json(body:unknown,status=200){return new Response(JSON.stringify(body),{status,headers:{...corsHeaders,"Content-Type":"application/json"}})}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:corsHeaders});
 if(req.method!=="POST")return json({error:"Method not allowed."},405);
 const authHeader=req.headers.get("Authorization")??"";
 const auth=authHeader.replace(/^Bearer\s+/i,"").trim();
 if(!auth)return json({error:"Please sign in to use AI Help."},401);
 const url=Deno.env.get("SUPABASE_URL")??"";let keys:Record<string,string>={};try{keys=JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS")??"{}")}catch{}
 const pub=Deno.env.get("SUPABASE_ANON_KEY")??keys.default??Deno.env.get("SUPABASE_PUBLISHABLE_KEY")??"";
 if(!url||!pub)return json({error:"Support service is not configured."},503);
 const verified=await fetch(url+"/auth/v1/user",{headers:{apikey:pub,Authorization:"Bearer "+auth}});
 if(!verified.ok)return json({error:"Your login session expired. Please sign in again."},401);
 const apiKey=Deno.env.get("GEMINI_API_KEY");if(!apiKey)return json({error:"Free AI Help is not configured yet. Add GEMINI_API_KEY to Supabase Edge Function secrets."},503);
 let body:{messages?:unknown;image_data_url?:unknown};try{body=await req.json()}catch{return json({error:"Invalid request."},400)}
 if(!Array.isArray(body.messages)||body.messages.length<1||body.messages.length>10)return json({error:"Please send a short chat message."},400);
 const msgs:Array<{role:"user"|"assistant";content:string}>=[];
 for(const item of body.messages){if(!item||typeof item!=="object")return json({error:"Invalid message."},400);const m=item as Record<string,unknown>;if((m.role!=="user"&&m.role!=="assistant")||typeof m.content!=="string"||!m.content.trim())return json({error:"Invalid message."},400);msgs.push({role:m.role,content:m.content.slice(0,2000)})}
 let imageData="";let imageMime="image/jpeg";
 if(body.image_data_url!==undefined){
  if(typeof body.image_data_url!=="string"||body.image_data_url.length>4200000)return json({error:"Screenshot format or size is not supported. Attach a smaller image."},400);
  const pieces=body.image_data_url.split(",");
  const mimeMatch=pieces.length===2?pieces[0].match(/^data:(image\/(?:jpeg|png|webp));base64$/i):null;
  if(!mimeMatch||!/^[A-Za-z0-9+/=]+$/.test(pieces[1]))return json({error:"Screenshot format is not supported. Use JPG, PNG or WebP."},400);
  imageMime=mimeMatch[1].toLowerCase();imageData=pieces[1];
 }
 const contents=msgs.map((m,i)=>{const parts:Array<Record<string,unknown>>=[{text:m.content}];if(i===msgs.length-1&&imageData&&m.role==="user")parts.push({inline_data:{mime_type:imageMime,data:imageData}});return{role:m.role==="assistant"?"model":"user",parts}});
 const response=await fetch("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent",{method:"POST",headers:{"x-goog-api-key":apiKey,"Content-Type":"application/json"},body:JSON.stringify({system_instruction:{parts:[{text:"You are MS Editor Media Hub's support assistant. Help with app login, signup, email confirmation, profile, posts, uploads, notifications, language and app usage. Give clear step-by-step answers in the user's language, especially simple Roman Urdu/Hindi when the user writes that way. Inspect attached screenshots carefully. Never ask for passwords, one-time codes, API keys or private recovery links. Do not claim you changed settings or fixed anything unless the user completed the action. Direct account changes to the app's secure Reset Password, Change Password or Change Account Email controls. Be concise and practical."}]},contents,generationConfig:{temperature:0.4,maxOutputTokens:650}}),signal:AbortSignal.timeout(65000)});
 if(!response.ok){const details=await response.text();console.error("Gemini provider error",response.status,details.slice(0,500));if(response.status===429)return json({error:"Free AI usage limit reached for now. Please try again later."},429);return json({error:"AI Help could not answer right now. Please try again shortly."},502)}
 const result=await response.json();const reply=(result.candidates??[]).flatMap((c:Record<string,unknown>)=>{const content=c.content as Record<string,unknown>|undefined;return Array.isArray(content?.parts)?(content!.parts as Array<Record<string,unknown>>).filter(p=>typeof p.text==="string").map(p=>p.text as string):[]}).join("\n").trim();
 return reply?json({reply:reply.slice(0,6000)}):json({error:"AI Help returned an empty response."},502);
});
