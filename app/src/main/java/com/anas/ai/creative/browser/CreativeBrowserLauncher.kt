package com.anas.ai.creative.browser

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.anas.ai.creative.models.CreativeProject
import com.anas.ai.creative.storage.CreativeProjectStorage
import java.io.File

/**
 * নিরাপদ FileProvider (`content://`) ব্যবহার করে তৈরি করা প্রজেক্ট এক্সটার্নাল ব্রাউজারে ওপেন বা ZIP শেয়ার করে।
 * কোনো অনিরাপদ `file://` URI এক্সপোজ করে না এবং Android Intent ডিসপ্যাচ সফল না হলে কখনো সফল দাবি করে না।
 */
class CreativeBrowserLauncher(
    private val context: Context,
    private val storage: CreativeProjectStorage
) {
    data class LaunchResult(
        val dispatched: Boolean,
        val targetPackage: String? = null,
        val fallbackToInAppPreview: Boolean = false,
        val messageBn: String
    )

    fun openInExternalBrowser(project: CreativeProject): LaunchResult {
        // মাল্টি-ফাইল CSS/JS/SVG সব ঠিকমতো দেখানোর জন্য _launch/index.html বান্ডেল অগ্রাধিকার দিই
        val bundleFile = project.bundleFilePath?.let { File(it) }?.takeIf { it.exists() }
        val entryFile = storage.resolveSafeFile(File(project.projectDirPath), project.entryFile)?.takeIf { it.exists() }
        val targetFile = bundleFile ?: entryFile
            ?: return LaunchResult(
                dispatched = false,
                fallbackToInAppPreview = false,
                messageBn = "প্রজেক্টের মূল HTML ফাইলটি খুঁজে পাওয়া যায়নি।"
            )

        if (!storage.isFileShareable(targetFile)) {
            return LaunchResult(
                dispatched = false,
                fallbackToInAppPreview = true,
                messageBn = "নিরাপত্তা নীতির কারণে ফাইলটি বাইরে শেয়ার করা যায়নি; ইন-অ্যাপ প্রিভিউ ব্যবহার করুন।"
            )
        }

        val authority = "${context.packageName}.fileprovider"
        val contentUri = try {
            FileProvider.getUriForFile(context, authority, targetFile)
        } catch (t: Throwable) {
            return LaunchResult(
                dispatched = false,
                fallbackToInAppPreview = true,
                messageBn = "নিরাপদ FileProvider URI তৈরি করা যায়নি (${t.javaClass.simpleName})।"
            )
        }

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "text/html")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val resolved = context.packageManager.resolveActivity(viewIntent, 0)
        return try {
            if (resolved != null) {
                context.startActivity(viewIntent)
                LaunchResult(
                    dispatched = true,
                    targetPackage = resolved.activityInfo?.packageName,
                    messageBn = "ব্রাউজার ওপেন করার নির্দেশ সফলভাবে পাঠানো হয়েছে।"
                )
            } else {
                val chooser = Intent.createChooser(viewIntent, "ব্রাউজার নির্বাচন করুন").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(chooser)
                LaunchResult(
                    dispatched = true,
                    messageBn = "ব্রাউজার নির্বাচন ডায়ালগ খোলা হয়েছে।"
                )
            }
        } catch (_: ActivityNotFoundException) {
            LaunchResult(
                dispatched = false,
                fallbackToInAppPreview = true,
                messageBn = "কোনো HTML ব্রাউজার অ্যাপ পাওয়া যায়নি; ইন-অ্যাপ প্রিভিউ ব্যবহার করুন।"
            )
        } catch (t: Throwable) {
            LaunchResult(
                dispatched = false,
                fallbackToInAppPreview = true,
                messageBn = "ব্রাউজার ওপেন করা যায়নি (${t.javaClass.simpleName}); ইন-অ্যাপ প্রিভিউ চালু আছে।"
            )
        }
    }

    fun shareProjectZip(project: CreativeProject): LaunchResult {
        val zipFile = storage.exportProjectAsZip(project)
            ?: return LaunchResult(false, messageBn = "ZIP ফাইল তৈরি করা যায়নি।")
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", zipFile)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "ANAS AI Project: ${project.name}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(sendIntent, "প্রজেক্ট শেয়ার/এক্সপোর্ট করুন").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
            LaunchResult(true, messageBn = "প্রজেক্ট ZIP শেয়ার শীট খোলা হয়েছে।")
        } catch (t: Throwable) {
            LaunchResult(false, messageBn = "শেয়ার করা যায়নি: ${t.javaClass.simpleName}")
        }
    }
}
