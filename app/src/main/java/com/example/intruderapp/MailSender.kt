package com.example.intruderapp

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Properties
import javax.activation.DataHandler
import javax.activation.FileDataSource
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart

object MailSender {
    suspend fun sendMail(context: Context, to: String, subject: String, body: String, attachments: List<File>) {
        withContext(Dispatchers.IO) {
            try {
                val prefs = context.getSharedPreferences("smtp_prefs", Context.MODE_PRIVATE)
                val host = prefs.getString("smtp_host", null) ?: return@withContext
                val port = prefs.getString("smtp_port", "587") ?: "587"
                val user = prefs.getString("smtp_user", null) ?: return@withContext
                val pass = prefs.getString("smtp_pass", null) ?: return@withContext

                android.util.Log.d("MailSender", "SMTP Config - Host: $host, Port: $port, User: $user")

                val props = Properties().apply {
                    put("mail.smtp.auth", "true")
                    put("mail.smtp.starttls.enable", "true")
                    put("mail.smtp.host", host)
                    put("mail.smtp.port", port)
                    put("mail.smtp.connectiontimeout", "30000")
                    put("mail.smtp.timeout", "30000")
                    put("mail.smtp.writetimeout", "30000")
                    put("mail.smtp.ssl.trust", host)
                    put("mail.smtp.ssl.enable", "false")
                }

                val session = Session.getInstance(props, object : javax.mail.Authenticator() {
                    override fun getPasswordAuthentication(): javax.mail.PasswordAuthentication {
                        return javax.mail.PasswordAuthentication(user, pass)
                    }
                })
                val msg = MimeMessage(session)
                msg.setFrom(InternetAddress(user))
                msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(to, false))
                msg.subject = subject

                val multipart: Multipart = MimeMultipart()
                // body
                val textPart = MimeBodyPart()
                textPart.setText(body)
                multipart.addBodyPart(textPart)
                // attachments
                attachments.forEach { f ->
                    if (f.exists() && f.length() > 0) {
                        android.util.Log.d("MailSender", "Adding attachment: ${f.name} (${f.length()} bytes)")
                        val attachPart = MimeBodyPart()
                        val fds = FileDataSource(f)
                        attachPart.dataHandler = DataHandler(fds)
                        attachPart.fileName = f.name
                        multipart.addBodyPart(attachPart)
                        android.util.Log.d("MailSender", "Attachment added successfully")
                    } else {
                        android.util.Log.w("MailSender", "Skipping attachment ${f.name} - doesn't exist or is empty")
                    }
                }

                msg.setContent(multipart)
                android.util.Log.d("MailSender", "Attempting to connect to SMTP server...")
                val transport = session.getTransport("smtp")
                android.util.Log.d("MailSender", "Connecting with credentials...")
                transport.connect(host, user, pass)
                android.util.Log.d("MailSender", "Connected successfully, sending message...")
                transport.sendMessage(msg, msg.allRecipients)
                android.util.Log.d("MailSender", "Message sent successfully")
                transport.close()
                android.util.Log.d("MailSender", "Connection closed")
                android.util.Log.d("MailSender", "✅ EMAIL SENT SUCCESSFULLY!")
            } catch (e: Exception) {
                android.util.Log.e("MailSender", "❌ EMAIL FAILED: ${e.message}")
                android.util.Log.e("MailSender", "Error type: ${e.javaClass.simpleName}")
                if (e.message?.contains("Authentication") == true) {
                    android.util.Log.e("MailSender", "This is an authentication error - check email credentials")
                }
                e.printStackTrace()
            }
        }
    }
}
