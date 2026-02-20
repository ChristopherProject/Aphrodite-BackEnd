package it.adrian.code;

import com.sun.net.httpserver.HttpServer;
import it.adrian.code.handler.auth.HandlerLogin;
import it.adrian.code.handler.auth.HandlerRegistration;
import it.adrian.code.handler.call.HandlerAnswerCall;
import it.adrian.code.handler.call.HandlerEndCall;
import it.adrian.code.handler.call.HandlerGetCallStatus;
import it.adrian.code.handler.call.HandlerInitiateCall;
import it.adrian.code.handler.chat.*;
import it.adrian.code.handler.media.HandlerSendAudio;
import it.adrian.code.handler.media.HandlerSendPhoto;
import it.adrian.code.handler.media.HandlerSendVideo;
import it.adrian.code.handler.otp.HandlerRequestOTP;
import it.adrian.code.handler.otp.HandlerResetPassword;
import it.adrian.code.handler.profile.HandlerUpdateProfileBiography;
import it.adrian.code.handler.profile.HandlerUpdateProfilePhoto;
import it.adrian.code.handler.search.HandlerFindUserById;
import it.adrian.code.handler.search.HandlerFindUserByName;
import it.adrian.code.handler.social.HandlerAddFriend;
import it.adrian.code.handler.social.HandlerBlockUser;
import it.adrian.code.handler.social.HandlerGetBlockedUsers;
import it.adrian.code.handler.social.HandlerGetFriends;
import it.adrian.code.handler.social.HandlerRemoveFriend;
import it.adrian.code.handler.social.HandlerUnblockUser;
import it.adrian.code.handler.story.HandlerCreateStory;
import it.adrian.code.handler.story.HandlerGetStories;
import it.adrian.code.handler.user.HandlerChangePassword;
import it.adrian.code.handler.user.HandlerGetMyUserInformation;
import it.adrian.code.handler.user.HandlerGetUserStatus;
import it.adrian.code.util.service.CallSignalingServer;
import it.adrian.code.util.system.Configuration;
import it.adrian.code.util.system.DynamicInstaller;
import it.adrian.code.util.web.Requests;
import lombok.Getter;

import java.net.InetSocketAddress;

public final class Main {

    @Getter
    private static final Configuration configuration = new Configuration();
    private static final String SERVER_NAME = configuration.getString("server_name");

    static {
        System.out.println("«" + SERVER_NAME + "» check and validate integrity..");
        if (!DynamicInstaller.checkMongoDB()) {
            DynamicInstaller.install();
        }
    }

    public static void main(String... args) throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(configuration.getInt("chat_server_port")), 0);
        server.createContext("/", Requests::corsSettings);

        System.out.println("«" + SERVER_NAME + "» init auth request..");
        server.createContext("/api/login", new HandlerLogin());                               //POST { "username": "Adrian", "password": "JAC419" }
        server.createContext("/api/register", new HandlerRegistration());                     //POST { "username": "Adrian", "password": "JAC419", "country_code": "+39", "number": "3519508016" }

        System.out.println("«" + SERVER_NAME + "» init user request..");
        server.createContext("/api/getMe", new HandlerGetMyUserInformation());                //GET
        server.createContext("/api/getUserById", new HandlerFindUserById());                  //GET  ?user_id=5288764
        server.createContext("/api/getUserByName", new HandlerFindUserByName());              //GET  ?username=Adrian
        server.createContext("/api/getUserStatus", new HandlerGetUserStatus());               //GET  ?user_id=5288764
        server.createContext("/api/changePassword", new HandlerChangePassword());             //POST { "current_password": "JAC419", "new_password": "JAC4192" }
        server.createContext("/api/updateProfilePhoto", new HandlerUpdateProfilePhoto());     //POST Content-Type: image/jpg|png, Body: binary
        server.createContext("/api/updateProfileBiography", new HandlerUpdateProfileBiography()); //POST { "profile_biography": "hey im using aphrodite" }

        System.out.println("«" + SERVER_NAME + "» init messaging request..");
        server.createContext("/api/sendMessage", new HandlerSendMessage());                   //POST ?chat_id=6741019 { "message": "ciao" }
        server.createContext("/api/editMessage", new HandlerEditMessage());                   //POST ?message_id=9824250 { "message_content": "edited!" }
        server.createContext("/api/deleteMessage", new HandlerDeleteMessage());               //GET  ?message_id=123123123
        server.createContext("/api/getUpdate", new HandlerChatUpdate());                     //GET  ?chat_id=6741019
        server.createContext("/api/replyMessage", new HandlerReplyMessage());                //GET  ?message_id=8994247&content=ciao

        System.out.println("«" + SERVER_NAME + "» init media request..");
        server.createContext("/api/sendPhoto", new HandlerSendPhoto());                      //POST ?chat_id=6741019 Content-Type: image/jpg|png
        server.createContext("/api/sendVideo", new HandlerSendVideo());                      //POST ?chat_id=6741019 Content-Type: video/mp4
        server.createContext("/api/sendAudio", new HandlerSendAudio());                      //POST ?chat_id=6741019 Content-Type: audio/mpeg|audio/mp4

        System.out.println("«" + SERVER_NAME + "» init otp request..");
        server.createContext("/api/requestOTP", new HandlerRequestOTP());                    //POST { "username": "Adrian", "email": "user@example.com" }
        server.createContext("/api/resetPassword", new HandlerResetPassword());              //POST { "username": "Adrian", "otp_code": "123456", "new_password": "newpass" }

        System.out.println("«" + SERVER_NAME + "» init call request..");
        server.createContext("/api/initiateCall", new HandlerInitiateCall());                //POST ?callee_id=6741019
        server.createContext("/api/answerCall", new HandlerAnswerCall());                    //GET  ?call_id=1234567&accept=true
        server.createContext("/api/endCall", new HandlerEndCall());                          //GET  ?call_id=1234567
        server.createContext("/api/getCallStatus", new HandlerGetCallStatus());              //GET  ?call_id=1234567

        System.out.println("«" + SERVER_NAME + "» init story request..");
        server.createContext("/api/createStory", new HandlerCreateStory());                  //POST Content-Type: image/jpg|png|video/mp4, ?caption=text
        server.createContext("/api/getStories", new HandlerGetStories());                    //GET  ?user_id=5288764

        System.out.println("«" + SERVER_NAME + "» init social request..");
        server.createContext("/api/addFriend", new HandlerAddFriend());                      //POST ?user_id=5288764
        server.createContext("/api/removeFriend", new HandlerRemoveFriend());                //POST ?user_id=5288764
        server.createContext("/api/getFriends", new HandlerGetFriends());                    //GET
        server.createContext("/api/blockUser", new HandlerBlockUser());                      //POST ?user_id=5288764
        server.createContext("/api/unblockUser", new HandlerUnblockUser());                  //POST ?user_id=5288764
        server.createContext("/api/getBlockedUsers", new HandlerGetBlockedUsers());          //GET

        server.setExecutor(null);
        server.start();
        System.out.println("«" + SERVER_NAME + "» server init done. REST API started on port " + configuration.getInt("chat_server_port"));

        // Start WebSocket signaling server for real-time call signaling (WebRTC)
        int signalingPort = configuration.getInt("signaling_server_port");
        CallSignalingServer signalingServer = new CallSignalingServer(signalingPort);
        signalingServer.start();
        System.out.println("«" + SERVER_NAME + "» WebSocket signaling started on port " + signalingPort);

        System.runFinalization();
        System.gc();
    }
}
