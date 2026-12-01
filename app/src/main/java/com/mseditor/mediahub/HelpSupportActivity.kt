package com.mseditor.mediahub
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class HelpSupportActivity : Activity() {
 private val black=Color.rgb(5,10,13); private val panel=Color.rgb(9,29,37); private val emerald=Color.rgb(0,210,190); private val gold=Color.rgb(224,183,83); private val white=Color.WHITE
 private val worker=Executors.newSingleThreadExecutor(); private val handler=Handler(Looper.getMainLooper())
 private lateinit var sendButton:TextView; private lateinit var input:EditText; private lateinit var messagesView:LinearLayout; private lateinit var chatScroll:ScrollView
 private var screenshotUri:Uri?=null; private var screenshotLabel:TextView?=null; private var screenshotPreview:ImageView?=null; private var uploadProgress:ProgressBar?=null; private var uploadStatus:TextView?=null; private var sendingScreenshot=false; private var sending=false
 private data class Message(val role:String,val content:String); private val history=mutableListOf<Message>()
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun bg(c:Int,s:Int=0)=GradientDrawable().apply{setColor(c);cornerRadius=dp(14).toFloat();if(s!=0)setStroke(dp(1),s)}
 private fun label(t:String,size:Float=14f,color:Int=white,bold:Boolean=false)=TextView(this).apply{text=t;textSize=size;setTextColor(color);if(bold)typeface=android.graphics.Typeface.DEFAULT_BOLD;AppTranslator.translate(t){x->if(text.toString()==t)text=x}}
 private fun button(t:String,primary:Boolean=false,action:()->Unit)=TextView(this).apply{text=t;gravity=Gravity.CENTER;textSize=14f;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(if(primary)black else white);background=bg(if(primary)emerald else panel,if(primary)0 else gold);setPadding(dp(10),dp(12),dp(10),dp(12));setOnClickListener{action()};AppTranslator.translate(t){x->if(text.toString()==t)text=x}}

 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState);window.statusBarColor=Color.BLACK;window.navigationBarColor=Color.BLACK
  AppTranslator.configure(this,getSharedPreferences("app_settings",MODE_PRIVATE).getString("language_code","en").orEmpty())
  val page=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(black)}
  val header=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(12),dp(14),dp(12));setBackgroundColor(panel)}
  header.addView(button("← Back"){finish()},LinearLayout.LayoutParams(dp(82),dp(44)));header.addView(label("HELP & SUPPORT",18f,emerald,true),LinearLayout.LayoutParams(0,-2,1f));page.addView(header)
  val tools=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))}
  tools.addView(label("Account & Support",16f,gold,true).apply{setPadding(0,dp(3),0,dp(8))})
  tools.addView(button("Password Reset / Change"){resetPassword()},LinearLayout.LayoutParams(-1,dp(48)))
  tools.addView(button("Change Account Email"){changeEmail()},LinearLayout.LayoutParams(-1,dp(48)).apply{topMargin=dp(8)});page.addView(tools)
  val chatTitleRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(8),dp(12),dp(8))};chatTitleRow.addView(label("AI Help Chat",17f,gold,true),LinearLayout.LayoutParams(0,-2,1f));chatTitleRow.addView(button("Copy Chat"){copyAllChat()},LinearLayout.LayoutParams(-2,dp(40)));page.addView(chatTitleRow)
  chatScroll=ScrollView(this).apply{isFillViewport=true};messagesView=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))};chatScroll.addView(messagesView);page.addView(chatScroll,LinearLayout.LayoutParams(-1,0,1f))
  val bottom=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(12));setBackgroundColor(panel)}
  val attachmentRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;visibility=View.GONE}
  screenshotPreview=ImageView(this).apply{scaleType=ImageView.ScaleType.CENTER_CROP;visibility=View.GONE};attachmentRow.addView(screenshotPreview,LinearLayout.LayoutParams(dp(56),dp(56)).apply{rightMargin=dp(10)})
  screenshotLabel=label("Screenshot attached • tap to remove",12f,gold).apply{visibility=View.GONE;setPadding(0,0,0,dp(5));setOnClickListener{clearScreenshot()}};attachmentRow.addView(screenshotLabel,LinearLayout.LayoutParams(0,-2,1f));bottom.addView(attachmentRow)
  uploadStatus=label("Sending screenshot to AI: 0%",11f,Color.LTGRAY).apply{visibility=View.GONE;setPadding(dp(2),dp(4),dp(2),dp(3))};bottom.addView(uploadStatus)
  uploadProgress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;progress=0;visibility=View.GONE};bottom.addView(uploadProgress,LinearLayout.LayoutParams(-1,dp(5)).apply{bottomMargin=dp(5)})
  val inputRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
  input=EditText(this).apply{hint="Apna masla yahan likhein...";textSize=15f;setTextColor(white);setHintTextColor(Color.LTGRAY);background=bg(black,emerald);setPadding(dp(12),dp(8),dp(12),dp(8));minLines=1;maxLines=4;inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE}
  inputRow.addView(input,LinearLayout.LayoutParams(0,dp(52),1f));inputRow.addView(button("📷"){chooseScreenshot()},LinearLayout.LayoutParams(dp(52),dp(52)).apply{leftMargin=dp(5)})
  sendButton=button("Send",true){sendMessage()};inputRow.addView(sendButton,LinearLayout.LayoutParams(dp(70),dp(52)).apply{leftMargin=dp(5)});bottom.addView(inputRow)
  bottom.addView(label("Screenshot AI ko analysis ke liye bheja jayega. Password ya private codes share na karein.",11f,Color.LTGRAY).apply{setPadding(dp(2),dp(6),dp(2),0)})
  page.addView(bottom);setContentView(page);val welcome="Hello! Main MS Editor Media Hub AI Help hoon. Apna masla likhein ya screenshot attach karein. Main step-by-step help karunga.";history.add(Message("assistant",welcome));addBubble("assistant",welcome)
 }
 private fun addBubble(role:String,text:String){val user=role=="user";val displayed=(if(user)"You: " else "AI Help: ")+text;val v=TextView(this).apply{this.text=displayed;textSize=14f;setTextColor(white);setPadding(dp(13),dp(11),dp(13),dp(11));background=bg(if(user)Color.rgb(8,50,48) else panel,if(user)emerald else gold);setLineSpacing(dp(3).toFloat(),1f);isClickable=true;isFocusable=true;setOnClickListener{copyText(displayed)}};messagesView.addView(v,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(9);if(user)leftMargin=dp(28)else rightMargin=dp(28)});chatScroll.post{chatScroll.fullScroll(View.FOCUS_DOWN)}}
 private fun copyText(value:String){val clipboard=getSystemService(CLIPBOARD_SERVICE) as ClipboardManager;clipboard.setPrimaryClip(ClipData.newPlainText("MS Editor Media Hub chat",value));Toast.makeText(this,"Text copied. Paste it wherever you need.",Toast.LENGTH_SHORT).show()}
 private fun copyAllChat(){if(history.isEmpty()){Toast.makeText(this,"Chat mein abhi text nahi hai.",Toast.LENGTH_SHORT).show();return};val transcript=history.joinToString("\n\n"){(if(it.role=="user")"You: " else "AI Help: ")+it.content};copyText(transcript)}
 private fun chooseScreenshot(){startActivityForResult(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(android.content.Intent.CATEGORY_OPENABLE);type="image/*"},PICK_IMAGE)}
 @Deprecated("Legacy activity result API retained for compatibility")
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:android.content.Intent?){super.onActivityResult(requestCode,resultCode,data);if(requestCode==PICK_IMAGE&&resultCode==RESULT_OK){screenshotUri=data?.data;if(screenshotUri!=null){showScreenshotPreview(screenshotUri!!);screenshotLabel?.visibility=View.VISIBLE;screenshotPreview?.visibility=View.VISIBLE;screenshotLabel?.text="Screenshot attached • tap to remove";(screenshotPreview?.parent as? View)?.visibility=View.VISIBLE}}}
 private fun clearScreenshot(){screenshotUri=null;screenshotPreview?.setImageDrawable(null);screenshotPreview?.visibility=View.GONE;screenshotLabel?.visibility=View.GONE;(screenshotPreview?.parent as? View)?.visibility=View.GONE}
 private fun showScreenshotPreview(uri:Uri){val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true};contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,bounds)}?:return;var sample=1;while(bounds.outWidth/sample>320||bounds.outHeight/sample>320)sample*=2;val bmp=contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample})};screenshotPreview?.setImageBitmap(bmp)}
 private fun sendMessage(){
  if(sending)return;val typed=input.text.toString().trim();val uri=screenshotUri
  if(typed.isBlank()&&uri==null){Toast.makeText(this,"Masla likhein ya screenshot attach karein.",Toast.LENGTH_SHORT).show();return}
  val prompt=typed.ifBlank{"Please inspect this screenshot and help me solve the issue."};history.add(Message("user",prompt));addBubble("user",prompt+(if(uri!=null)"\n[ Screenshot attached ]"else""));input.setText("");clearScreenshot();sendingScreenshot=uri!=null;setSending(true)
  worker.execute{val result=runCatching{
   val token=getSharedPreferences("auth_session",MODE_PRIVATE).getString("access_token","").orEmpty();require(token.isNotBlank()){"Login session nahi mili. Dobara sign in karein."}
   val image=uri?.let{encodeImage(it)};val payload=JSONObject().put("messages",JSONArray().apply{history.takeLast(10).forEach{put(JSONObject().put("role",it.role).put("content",it.content.take(2000)))}});if(image!=null)payload.put("image_data_url",image)
   val conn=URL("$SUPABASE_URL/functions/v1/ai-help-chat").openConnection() as HttpURLConnection
   try{conn.requestMethod="POST";conn.connectTimeout=20000;conn.readTimeout=70000;conn.doOutput=true;conn.setRequestProperty("apikey",SUPABASE_KEY);conn.setRequestProperty("Authorization","Bearer $token");conn.setRequestProperty("Content-Type","application/json");val requestBytes=payload.toString().toByteArray(Charsets.UTF_8);conn.setFixedLengthStreamingMode(requestBytes.size);conn.outputStream.use{out->var offset=0;val chunkSize=16*1024;while(offset<requestBytes.size){val count=minOf(chunkSize,requestBytes.size-offset);out.write(requestBytes,offset,count);offset+=count;if(sendingScreenshot){val percent=(offset*100/requestBytes.size).coerceIn(0,100);handler.post{uploadProgress?.progress=percent;uploadStatus?.text=if(percent>=100)"Screenshot sent • AI is analyzing..." else "Sending screenshot to AI: $percent%"}}};out.flush()}
    val code=conn.responseCode;val raw=(if(code in 200..299)conn.inputStream else conn.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
    if(code !in 200..299)throw Exception(runCatching{JSONObject(raw).optString("error")}.getOrNull().orEmpty().ifBlank{"AI Help request failed (HTTP $code)."});JSONObject(raw).optString("reply").ifBlank{"AI se jawab nahi mila. Dobara try karein."}
   }finally{conn.disconnect()}
  };handler.post{setSending(false);result.onSuccess{history.add(Message("assistant",it));addBubble("assistant",it)}.onFailure{addBubble("assistant","AI Help abhi connect nahi ho saka: ${it.message}")}}
  }
 }
 private fun setSending(v:Boolean){sending=v;sendButton.isEnabled=!v;sendButton.text=if(v)"..."else"Send";input.isEnabled=!v;val show=v&&sendingScreenshot;uploadStatus?.visibility=if(show)View.VISIBLE else View.GONE;uploadProgress?.visibility=if(show)View.VISIBLE else View.GONE;if(show){uploadProgress?.progress=0;uploadStatus?.text="Sending screenshot to AI: 0%"}else if(!v){uploadProgress?.progress=0;sendingScreenshot=false}}
 private fun encodeImage(uri:Uri):String{
  val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true};contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,bounds)}?:throw Exception("Screenshot read nahi ho saki.");require(bounds.outWidth>0&&bounds.outHeight>0){"Image valid nahi hai."}
  var sample=1;while(bounds.outWidth/sample>1600||bounds.outHeight/sample>1600)sample*=2
  var bmp=contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample})}?:throw Exception("Screenshot decode nahi hua.")
  if(bmp.width>1280||bmp.height>1280){val scale=minOf(1280f/bmp.width,1280f/bmp.height);val resized=Bitmap.createScaledBitmap(bmp,(bmp.width*scale).toInt(),(bmp.height*scale).toInt(),true);if(resized!==bmp)bmp.recycle();bmp=resized}
  val bytes=java.io.ByteArrayOutputStream().use{bmp.compress(Bitmap.CompressFormat.JPEG,72,it);it.toByteArray()};bmp.recycle();require(bytes.size<=3*1024*1024){"Screenshot bahut badi hai. Chhoti image select karein."};return "data:image/jpeg;base64,"+Base64.encodeToString(bytes,Base64.NO_WRAP)
 }
 private fun resetPassword(){
  val f=EditText(this).apply{hint="Account email";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;setTextColor(white);setHintTextColor(Color.LTGRAY);background=bg(panel,emerald);setPadding(dp(12),dp(12),dp(12),dp(12))}
  AlertDialog.Builder(this).setTitle("Reset Password").setMessage("Password reset link email par bheja jayega.").setView(f).setNegativeButton("Cancel",null).setPositiveButton("Send Reset Link"){_,_->val email=f.text.toString().trim();if(!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches())Toast.makeText(this,"Valid email enter karein.",Toast.LENGTH_SHORT).show()else {val redirect=java.net.URLEncoder.encode("msmediahub://password-reset","UTF-8");authRequest("POST","/auth/v1/recover?redirect_to=$redirect",JSONObject().put("email",email),""){Toast.makeText(this,"Password reset/change email bhej diya. Email link app mein New Password page kholega.",Toast.LENGTH_LONG).show()}}}.show()
 }
 private fun changeEmail(){
  val f=EditText(this).apply{hint="New email address";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;setTextColor(white);setHintTextColor(Color.LTGRAY);background=bg(panel,emerald);setPadding(dp(12),dp(12),dp(12),dp(12))}
  AlertDialog.Builder(this).setTitle("Change Account Email").setMessage("New email par confirmation bheja jayega. Secure email change enabled ho to current email par bhi confirmation aa sakta hai.").setView(f).setNegativeButton("Cancel",null).setPositiveButton("Request Change"){_,_->val email=f.text.toString().trim();if(!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches())Toast.makeText(this,"Valid email enter karein.",Toast.LENGTH_SHORT).show()else authRequest("PUT","/auth/v1/user",JSONObject().put("email",email),currentToken()){Toast.makeText(this,"Email change request bhej di. Confirmation email check karein.",Toast.LENGTH_LONG).show()}}.show()
 }
 private fun changePassword(){
  val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(4),dp(4),dp(4),dp(4))}
  val p=EditText(this).apply{hint="New password (8+ characters)";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;setTextColor(white);setHintTextColor(Color.LTGRAY);background=bg(panel,emerald);setPadding(dp(12),dp(12),dp(12),dp(12))}
  val c=EditText(this).apply{hint="Confirm new password";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;setTextColor(white);setHintTextColor(Color.LTGRAY);background=bg(panel,emerald);setPadding(dp(12),dp(12),dp(12),dp(12))}
  box.addView(p);box.addView(c,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)})
  AlertDialog.Builder(this).setTitle("Change Password").setMessage("Account mein sign in hona zaroori hai.").setView(box).setNegativeButton("Cancel",null).setPositiveButton("Update Password"){_,_->if(p.text.length<8||p.text.toString()!=c.text.toString())Toast.makeText(this,"Password 8+ characters ka ho aur dono match karein.",Toast.LENGTH_LONG).show()else authRequest("PUT","/auth/v1/user",JSONObject().put("password",p.text.toString()),currentToken()){Toast.makeText(this,"Password update ho gaya.",Toast.LENGTH_LONG).show()}}.show()
 }
 private fun currentToken()=getSharedPreferences("auth_session",MODE_PRIVATE).getString("access_token","").orEmpty()
 private fun authRequest(method:String,path:String,body:JSONObject,token:String,onSuccess:()->Unit){
  worker.execute{val result=runCatching{val conn=URL(SUPABASE_URL+path).openConnection() as HttpURLConnection;try{conn.requestMethod=method;conn.connectTimeout=20000;conn.readTimeout=25000;conn.doOutput=true;conn.setRequestProperty("apikey",SUPABASE_KEY);if(token.isNotBlank())conn.setRequestProperty("Authorization","Bearer $token");conn.setRequestProperty("Content-Type","application/json");conn.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))};val code=conn.responseCode;val raw=(if(code in 200..299)conn.inputStream else conn.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty();if(code !in 200..299){val e=runCatching{JSONObject(raw)}.getOrNull();throw Exception(e?.optString("msg").orEmpty().ifBlank{e?.optString("message").orEmpty().ifBlank{"Request failed (HTTP $code)."}})};Unit}finally{conn.disconnect()}}
   handler.post{result.onSuccess{onSuccess()}.onFailure{Toast.makeText(this,it.message?: "Request failed.",Toast.LENGTH_LONG).show()}}
  }
 }
 override fun onDestroy(){super.onDestroy();worker.shutdownNow()}
 companion object{private const val PICK_IMAGE=9201;private const val SUPABASE_URL="https://mgjrrgsbddppffnvnmgs.supabase.co";private const val SUPABASE_KEY="sb_publishable_itipFHFloN9JGgcW4wffvA_LjDoGoGr"}
}
