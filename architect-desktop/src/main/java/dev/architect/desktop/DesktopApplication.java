package dev.architect.desktop;

import dev.architect.commands.PrototypeSession;
import dev.architect.mcp.LocalAttachment;
import java.awt.*;
import java.awt.event.*;
import javax.swing.*;

public final class DesktopApplication {
  private DesktopApplication() {}

  public static void launch() {
    SwingUtilities.invokeLater(
        () -> {
          var session = new PrototypeSession();
          var frame = new JFrame("Architect · Phase 0 prototype");
          frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
          frame.add(new PrototypePanel(session), BorderLayout.CENTER);
          var endpointButton = new JButton("Enable read-only MCP attachment");
          var connection = new JTextArea(3, 50);
          connection.setEditable(false);
          connection.setLineWrap(true);
          connection.getAccessibleContext().setAccessibleName("Local MCP connection details");
          var attachment = new LocalAttachment[1];
          endpointButton.addActionListener(
              event -> {
                endpointButton.setEnabled(false);
                new SwingWorker<LocalAttachment, Void>() {
                  @Override
                  protected LocalAttachment doInBackground() throws Exception {
                    if (attachment[0] != null) {
                      attachment[0].close();
                      return null;
                    }
                    return new LocalAttachment(session);
                  }

                  @Override
                  protected void done() {
                    try {
                      attachment[0] = get();
                      if (!frame.isDisplayable() && attachment[0] != null) {
                        attachment[0].close();
                        attachment[0] = null;
                      }
                      connection.setText(
                          attachment[0] == null
                              ? "Attachment disabled"
                              : attachment[0].endpoint()
                                  + "\nAuthorization: Bearer "
                                  + attachment[0].credential());
                      endpointButton.setText(
                          attachment[0] == null
                              ? "Enable read-only MCP attachment"
                              : "Disable MCP and revoke credential");
                    } catch (Exception ex) {
                      connection.setText(
                          "Could not change endpoint state; close this window to revoke attachment.");
                    }
                    endpointButton.setEnabled(true);
                  }
                }.execute();
              });
          var controls = new JPanel(new BorderLayout());
          controls.add(endpointButton, BorderLayout.NORTH);
          controls.add(connection, BorderLayout.CENTER);
          frame.add(controls, BorderLayout.SOUTH);
          frame.addWindowListener(
              new WindowAdapter() {
                @Override
                public void windowClosed(WindowEvent event) {
                  if (attachment[0] != null)
                    Thread.ofPlatform()
                        .start(
                            () -> {
                              try {
                                attachment[0].close();
                              } catch (Exception ex) {
                                System.err.println("MCP shutdown failed");
                              }
                            });
                }
              });
          frame.setSize(1150, 700);
          frame.setLocationByPlatform(true);
          frame.setVisible(true);
        });
  }
}
